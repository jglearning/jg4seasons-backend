package com.jglearning.jg4seasons.listening;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import com.jglearning.jg4seasons.listening.api.ListeningDay;
import com.jglearning.jg4seasons.listening.api.ListeningUsage;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 일별 사용량의 하루 값(ADR 0041): 그날 저장된 구간(listening_segment.created_at)과 처음 완료한 시각(lesson_progress.completed_at). created_at은 DB
 * 기본값이라 테스트 시계와 무관 — 여기서는 직접 넣는다.
 */
@IntegrationTest
@Transactional
class ListeningUsageTest {

    /** 2026-12-02 00:00 KST */
    static final Instant FROM = Instant.parse("2026-12-01T15:00:00Z");

    static final Instant TO = FROM.plusSeconds(86_400);

    @Autowired
    ListeningUsage usage;

    @Autowired
    JdbcTemplate jdbc;

    TestData data;
    long academyId;
    Map<String, Long> tracks;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("하루 집계 학원");
        tracks = data.lessonContent("L2-B1-05", 1, 1, List.of("us_w", "us_m"));
    }

    private AcademyStudents students(Long... ids) {
        return AcademyStudents.of(academyId, List.of(ids));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** 세션 하나와 그 세션의 구간 하나. 세션은 구간보다 먼저 만들어진다 */
    private void heard(long student, String track, Instant segmentSavedAt) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(
                            "insert into listening_session (client_session_id, student_id, track_id, started_at,"
                                    + " last_seen_at, created_at) values (?, ?, ?, ?, ?, ?)",
                            Statement.RETURN_GENERATED_KEYS);
                    ps.setString(1, UUID.randomUUID().toString());
                    ps.setLong(2, student);
                    ps.setLong(3, tracks.get(track));
                    ps.setObject(4, utc(segmentSavedAt.minusSeconds(60)));
                    ps.setObject(5, utc(segmentSavedAt));
                    ps.setObject(6, utc(segmentSavedAt.minusSeconds(60)));
                    return ps;
                },
                key);
        jdbc.update(
                "insert into listening_segment (listening_session_id, start_ms, end_ms, recorded_at, created_at)"
                        + " values (?, 0, 1000, ?, ?)",
                Objects.requireNonNull(key.getKey()).longValue(),
                utc(segmentSavedAt),
                utc(segmentSavedAt));
    }

    private void completed(long student, String lessonCode, Instant at) {
        jdbc.update(
                "insert into lesson_progress (student_id, lesson_id, status, completed_at) values (?, ?, 'completed', ?)",
                student,
                data.lessonId(lessonCode),
                utc(at));
    }

    @Test
    void 그날_저장된_구간의_학생과_학생_음원_쌍을_센다() {
        long a = data.student(academyId, "가");
        long b = data.student(academyId, "나");
        heard(a, "p1:us_w", FROM.plusSeconds(3_600));
        heard(a, "p1:us_w", FROM.plusSeconds(7_200)); // 같은 음원을 다시: 쌍은 1
        heard(a, "p1:us_m", FROM.plusSeconds(7_200));
        heard(b, "p1:us_w", FROM.plusSeconds(60));

        assertThat(usage.dayOf(students(a, b), FROM, TO)).isEqualTo(new ListeningDay(2, 3, 0));
    }

    @Test
    void 구간의_created_at이_경계_밖이면_세지_않는다() {
        long a = data.student(academyId, "가");
        long b = data.student(academyId, "나");
        long c = data.student(academyId, "다");
        heard(a, "p1:us_w", FROM); // 시작 포함
        heard(b, "p1:us_w", FROM.minusSeconds(1));
        heard(c, "p1:us_w", TO); // 끝 제외

        assertThat(usage.dayOf(students(a, b, c), FROM, TO)).isEqualTo(new ListeningDay(1, 1, 0));
    }

    @Test
    void 전날_시작한_세션에_오늘_들어온_구간을_세고_전날_구간은_섞지_않는다() {
        // 앱을 켜 둔 채 자정을 넘기거나 쌓아 둔 구간을 다음 날 보낸 장면. 세션 시작 시각으로 좁히면 놓친다
        long a = data.student(academyId, "가");
        heard(a, "p1:us_w", FROM.minusSeconds(82_800)); // 전날 01:00 KST, 세션도 전날
        Instant today = FROM.plusSeconds(3_600);
        jdbc.update(
                "insert into listening_segment (listening_session_id, start_ms, end_ms, recorded_at, created_at)"
                        + " select id, 1000, 2000, ?, ? from listening_session where student_id = ?",
                utc(today),
                utc(today),
                a);
        jdbc.update("update listening_session set last_seen_at = ? where student_id = ?", utc(today), a);

        assertThat(usage.dayOf(students(a), FROM, TO)).isEqualTo(new ListeningDay(1, 1, 0));
        assertThat(usage.dayOf(students(a), FROM.minusSeconds(86_400), FROM)).isEqualTo(new ListeningDay(1, 1, 0));
    }

    @Test
    void 자정_직전에_세션을_갱신하고_직후에_저장된_구간도_센다() {
        // flush가 last_seen_at을 앱 시각으로 고친 뒤 구간을 넣는다. 그 사이 자정을 넘거나 앱 시계가 DB보다 늦으면
        // 세션의 last_seen_at이 그날 시작보다 앞선다(여유 1시간 안)
        long a = data.student(academyId, "가");
        heard(a, "p1:us_w", FROM.plusMillis(100));
        jdbc.update(
                "update listening_session set last_seen_at = ? where student_id = ?", utc(FROM.minusSeconds(3_000)), a);

        assertThat(usage.dayOf(students(a), FROM, TO)).isEqualTo(new ListeningDay(1, 1, 0));
    }

    @Test
    void 다음_날_같은_음원을_다시_들어도_그날_값은_그대로() {
        long a = data.student(academyId, "가");
        heard(a, "p1:us_w", FROM.plusSeconds(3_600));
        ListeningDay before = usage.dayOf(students(a), FROM, TO);

        heard(a, "p1:us_w", TO.plusSeconds(3_600));

        assertThat(usage.dayOf(students(a), FROM, TO)).isEqualTo(before).isEqualTo(new ListeningDay(1, 1, 0));
        assertThat(usage.dayOf(students(a), TO, TO.plusSeconds(86_400))).isEqualTo(new ListeningDay(1, 1, 0));
    }

    @Test
    void 묶음_밖_학생은_세지_않는다() {
        long mine = data.student(academyId, "우리");
        long other = data.student(data.academy("다른 학원"), "남");
        heard(mine, "p1:us_w", FROM.plusSeconds(60));
        heard(other, "p1:us_w", FROM.plusSeconds(60));
        heard(other, "p1:us_m", FROM.plusSeconds(60));
        completed(other, "L2-B1-05", FROM.plusSeconds(60));

        assertThat(usage.dayOf(students(mine), FROM, TO)).isEqualTo(new ListeningDay(1, 1, 0));
    }

    @Test
    void 완료한_회차는_completed_at이_그날인_것() {
        long a = data.student(academyId, "가");
        long b = data.student(academyId, "나");
        completed(a, "L2-B1-04", FROM);
        completed(a, "L2-B1-05", TO.minusSeconds(1));
        completed(b, "L2-B1-05", FROM.minusSeconds(1));
        completed(b, "L2-B1-06", TO);

        assertThat(usage.dayOf(students(a, b), FROM, TO)).isEqualTo(new ListeningDay(0, 0, 2));
    }

    @Test
    void 빈_묶음은_0() {
        assertThat(usage.dayOf(students(), FROM, TO)).isEqualTo(new ListeningDay(0, 0, 0));
    }
}
