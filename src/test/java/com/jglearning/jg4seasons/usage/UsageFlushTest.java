package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실제 flush와 사용량(이슈 #100 완료 조건): 새 구간이 저장되면 오늘 뷰와 일별 계산이 함께 늘고 서로 같다. 전부 버려진 요청과 어제 받은 구간의 재전송은 둘 다 그대로. 뷰는 DB 시각,
 * 구간 created_at도 DB 시각이라 테스트 시계를 DB 지금 시각에 맞춘다. 한국 자정 60초 전이면 건너뛴다.
 */
@IntegrationTest
@Transactional
class UsageFlushTest {

    static final String URL = "/api/v1/listening/flush";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    UsageDayCounter counter;

    TestData data;
    long academyId;
    long classId;
    LocalDate today;
    Instant now;
    Map<String, Long> tracks;

    @BeforeEach
    void setUp() {
        long secondsToNextDay = Objects.requireNonNull(jdbc.queryForObject(
                "select timestampdiff(second, utc_timestamp(),"
                        + " timestamp(date(utc_timestamp() + interval 9 hour)) - interval 9 hour + interval 1 day)",
                Long.class));
        assumeTrue(secondsToNextDay > 60, "한국 자정 직전이라 건너뜀");
        LocalDateTime dbNow = jdbc.queryForObject("select utc_timestamp()", LocalDateTime.class);
        now = dbNow.toInstant(ZoneOffset.UTC);
        clock.set(now);
        today = LocalDate.ofInstant(now, UsageDailyJob.SEOUL);
        data = new TestData(jdbc);
        academyId = data.academy("flush 사용량 학원");
        classId = data.clazz(academyId, "L2-B1", "flush 반", TestData.uniqueAccessCode(), "active");
        data.session(classId, 5, "L2-B1-05", today, "scheduled");
        tracks = data.lessonContent("L2-B1-05", 1, 2, List.of("us_w", "us_m"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private long enrolledStudent(String name) {
        long id = data.student(academyId, name);
        data.enroll(classId, id);
        return id;
    }

    private void flush(long student, String clientSessionId, String track, int start, int end) {
        String json = "{\"clientSessionId\":\"" + clientSessionId + "\",\"trackId\":" + tracks.get(track)
                + ",\"startedAt\":\"" + now.minusSeconds(60) + "\",\"userAgent\":\"test\",\"segments\":[{\"startMs\":"
                + start + ",\"endMs\":" + end + ",\"recordedAt\":\"" + now.minusSeconds(1) + "\"}],\"final\":false}";
        assertThat(mvc.post()
                        .uri(URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(cookies.studentAccess(student, academyId), AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .content(json)
                        .exchange())
                .hasStatusOk();
    }

    /** [오늘 뷰 들은 학생, 오늘 뷰 학생·음원 쌍, 일별 계산 들은 학생, 일별 계산 쌍] */
    private List<Integer> counts() {
        Map<String, Object> view = jdbc.queryForMap(
                "select listened_students, listened_tracks from usage_today where academy_id = ?", academyId);
        UsageCounts daily = counter.count(academyId, today, false);
        return List.of(
                ((Number) view.get("listened_students")).intValue(),
                ((Number) view.get("listened_tracks")).intValue(),
                daily.listenedStudents(),
                daily.listenedTracks());
    }

    @Test
    void 새_구간은_뷰와_일별_계산을_함께_늘리고_버려진_요청은_그대로() {
        long stays = enrolledStudent("남는 학생");
        long inactive = enrolledStudent("비활성 될 학생");
        long leaving = enrolledStudent("나갈 학생");
        flush(inactive, UUID.randomUUID().toString(), "p1:us_w", 0, 1000);
        flush(leaving, UUID.randomUUID().toString(), "p1:us_w", 0, 1000);
        jdbc.update("update `user` set status = 'inactive' where id = ?", inactive);
        data.leave(classId, leaving);
        assertThat(counts()).as("퇴원·비활성 학생의 오늘 기록").containsExactly(2, 2, 2, 2);

        String session = UUID.randomUUID().toString();
        flush(stays, session, "p1:us_w", 0, 1000);
        assertThat(counts()).as("새 구간").containsExactly(3, 3, 3, 3);

        flush(stays, UUID.randomUUID().toString(), "p1:us_m", -5, 100);
        assertThat(counts()).as("전부 버려진 요청").containsExactly(3, 3, 3, 3);
    }

    @Test
    void 어제_받은_구간을_오늘_다시_보내도_오늘_값과_구간_행이_그대로() {
        // 같은 날 재전송은 이미 세어진 쌍이라 값이 변할 수 없다 — 날을 넘겨야 중복 저장이 오늘 값으로 드러난다
        long student = enrolledStudent("어제 들은 학생");
        String session = UUID.randomUUID().toString();
        flush(student, session, "p1:us_w", 0, 1000);
        jdbc.update(
                "update listening_segment g join listening_session s on s.id = g.listening_session_id"
                        + " set g.created_at = g.created_at - interval 1 day where s.client_session_id = ?",
                session);
        jdbc.update(
                "update listening_session set created_at = created_at - interval 1 day,"
                        + " last_seen_at = last_seen_at - interval 1 day where client_session_id = ?",
                session);
        jdbc.update(
                "update track_progress set last_played_at = last_played_at - interval 1 day where student_id = ?",
                student);
        assertThat(counts()).as("어제로 옮긴 뒤").containsExactly(0, 0, 0, 0);
        Integer before = segmentRows(session);

        flush(student, session, "p1:us_w", 0, 1000);

        assertThat(counts()).as("어제 받은 구간 재전송").containsExactly(0, 0, 0, 0);
        assertThat(segmentRows(session)).isEqualTo(before);
    }

    private Integer segmentRows(String session) {
        return jdbc.queryForObject(
                "select count(*) from listening_segment g join listening_session s on s.id = g.listening_session_id"
                        + " where s.client_session_id = ?",
                Integer.class,
                session);
    }
}
