package com.jglearning.jg4seasons.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.UsageFixtures;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 집계용 뷰(ADR 0041). usage_today는 DB 시각(UTC_TIMESTAMP)으로 한국 날짜를 정하므로 테스트도 DB 시각 기준으로 데이터를 넣는다. 한국 자정 60초 전이면 건너뛴다(경계를
 * 넘으면 오늘이 바뀐다).
 */
@IntegrationTest
@Transactional
class UsageViewTest {

    @Autowired
    JdbcTemplate jdbc;

    TestData data;
    long academyId;
    long otherAcademyId;
    Map<String, Long> tracks;
    LocalDateTime todayStart;

    @BeforeEach
    void setUp() {
        long secondsToNextDay = Objects.requireNonNull(jdbc.queryForObject(
                "select timestampdiff(second, utc_timestamp(),"
                        + " timestamp(date(utc_timestamp() + interval 9 hour)) - interval 9 hour + interval 1 day)",
                Long.class));
        assumeTrue(secondsToNextDay > 60, "한국 자정 직전이라 건너뜀");
        todayStart = jdbc.queryForObject(
                "select timestamp(date(utc_timestamp() + interval 9 hour)) - interval 9 hour", LocalDateTime.class);
        data = new TestData(jdbc);
        academyId = data.academy("사용량 학원");
        otherAcademyId = data.academy("다른 사용량 학원");
        tracks = data.lessonContent("L2-B1-05", 1, 1, List.of("us_w", "us_m"));
    }

    private Map<String, Object> today(long academy) {
        return jdbc.queryForMap("select * from usage_today where academy_id = ?", academy);
    }

    private long value(long academy, String column) {
        return ((Number) today(academy).get(column)).longValue();
    }

    private void played(long student, String track, LocalDateTime at) {
        jdbc.update(
                "insert into track_progress (student_id, track_id, merged_ranges, last_played_at) values (?, ?, '[]', ?)",
                student,
                tracks.get(track),
                at);
    }

    private void completed(long student, String lessonCode, LocalDateTime at) {
        jdbc.update(
                "insert into lesson_progress (student_id, lesson_id, status, completed_at) values (?, ?, 'completed', ?)",
                student,
                data.lessonId(lessonCode),
                at);
    }

    @Test
    void 오늘_들은_학생과_음원은_last_played_at이_오늘인_학생_음원_쌍이다() {
        long a = data.student(academyId, "가");
        long b = data.student(academyId, "나");
        long c = data.student(academyId, "다");
        played(a, "p1:us_w", todayStart);
        played(a, "p1:us_m", todayStart.plusHours(3));
        played(b, "p1:us_w", todayStart.plusMinutes(1));
        played(c, "p1:us_w", todayStart.minusSeconds(1));

        assertThat(value(academyId, "listened_students")).isEqualTo(2);
        assertThat(value(academyId, "listened_tracks")).isEqualTo(3);
    }

    @Test
    void 퇴원_비활성_학생의_오늘_기록도_센다() {
        UsageFixtures.Enrolled cases = UsageFixtures.enrolledCases(data, jdbc, academyId, otherAcademyId);
        played(cases.left(), "p1:us_w", todayStart.plusMinutes(5));
        played(cases.inactive(), "p1:us_w", todayStart.plusMinutes(5));

        assertThat(value(academyId, "listened_students")).isEqualTo(2);
        assertThat(value(academyId, "enrolled_students")).isEqualTo(UsageFixtures.ENROLLED);
    }

    @Test
    void 집계_대상은_활성_학생이_같은_학원의_진행_중인_반에_지금_있을_때만() {
        UsageFixtures.enrolledCases(data, jdbc, academyId, otherAcademyId);

        assertThat(value(academyId, "enrolled_students")).isEqualTo(UsageFixtures.ENROLLED);
        assertThat(value(otherAcademyId, "enrolled_students")).isZero();
    }

    @Test
    void 다른_학원_기록은_섞이지_않는다() {
        long mine = data.student(academyId, "우리");
        long theirs = data.student(otherAcademyId, "남");
        played(mine, "p1:us_w", todayStart.plusMinutes(1));
        played(theirs, "p1:us_w", todayStart.plusMinutes(1));
        played(theirs, "p1:us_m", todayStart.plusMinutes(1));
        completed(theirs, "L2-B1-05", todayStart.plusMinutes(1));

        assertThat(value(academyId, "listened_students")).isEqualTo(1);
        assertThat(value(academyId, "listened_tracks")).isEqualTo(1);
        assertThat(value(academyId, "completed_lessons")).isZero();
        assertThat(value(otherAcademyId, "listened_tracks")).isEqualTo(2);
    }

    @Test
    void 오늘_완료한_회차는_completed_at이_오늘인_학생_회차_쌍() {
        long a = data.student(academyId, "가");
        long b = data.student(academyId, "나");
        completed(a, "L2-B1-04", todayStart);
        completed(a, "L2-B1-05", todayStart.plusHours(2));
        completed(b, "L2-B1-05", todayStart.minusSeconds(1));

        assertThat(value(academyId, "completed_lessons")).isEqualTo(2);
    }

    @Test
    void 기록이_없는_활성_학원은_0_정지된_학원은_없다() {
        jdbc.update("update academy set status = 'suspended' where id = ?", otherAcademyId);

        assertThat(today(academyId))
                .containsEntry("enrolled_students", 0L)
                .containsEntry("listened_students", 0L)
                .containsEntry("listened_tracks", 0L)
                .containsEntry("completed_lessons", 0L);
        assertThat(jdbc.queryForObject(
                        "select count(*) from usage_today where academy_id = ?", Integer.class, otherAcademyId))
                .isZero();
    }

    @Test
    void usage_daily_latest는_마지막_저장_날짜의_한국_0시_초() {
        jdbc.update(
                "insert into usage_daily (academy_id, usage_date, listened_students, listened_tracks, completed_lessons)"
                        + " values (?, ?, 0, 0, 0), (?, ?, 0, 0, 0)",
                academyId,
                LocalDate.of(2026, 11, 30),
                academyId,
                LocalDate.of(2026, 12, 1));

        assertThat(latest(academyId)).isEqualTo(1796050800L); // 2026-12-01 00:00 KST = 2026-11-30T15:00Z
    }

    @Test
    void 저장한_적이_없으면_생성_한국_날짜의_전날_0시_정지된_학원도_1행() {
        // 2026-11-20 16:00Z = 11/21 01:00 KST에 만든 학원 → 전날 11/20 00:00 KST = 2026-11-19T15:00Z
        jdbc.update(
                "update academy set created_at = ?, status = 'suspended' where id = ?",
                LocalDateTime.of(2026, 11, 20, 16, 0),
                otherAcademyId);

        assertThat(latest(otherAcademyId)).isEqualTo(1795100400L);
    }

    @Test
    void 다른_학원의_저장_날짜는_섞이지_않는다() {
        // 섞이면 저장이 멈춘 학원도 다른 학원의 최신 날짜로 보여 저장 지연 알림이 울리지 않는다
        jdbc.update(
                "update academy set created_at = ? where id = ?",
                LocalDateTime.of(2026, 11, 20, 16, 0),
                otherAcademyId);
        jdbc.update(
                "insert into usage_daily (academy_id, usage_date, listened_students, listened_tracks, completed_lessons)"
                        + " values (?, ?, 0, 0, 0)",
                academyId,
                LocalDate.of(2026, 12, 1));

        assertThat(latest(academyId)).isEqualTo(1796050800L);
        assertThat(latest(otherAcademyId)).isEqualTo(1795100400L);
    }

    @Test
    void DB_세션_시간대는_UTC다() {
        // 구간·학원의 created_at은 DB 기본값(CURRENT_TIMESTAMP)이라 세션 시간대가 UTC가 아니면 날짜가 밀린다
        assertThat(jdbc.queryForObject("select timestampdiff(second, utc_timestamp(), now())", Long.class))
                .isZero();
    }

    private long latest(long academy) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "select latest_date_timestamp_seconds from usage_daily_latest where academy_id = ?",
                Long.class,
                academy));
    }
}
