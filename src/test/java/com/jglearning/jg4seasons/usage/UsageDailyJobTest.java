package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.UsageFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 일별 사용량 저장(ADR 0041). 시계 2026-12-04 01:10 KST → 어제 12/3, 창 11/3~12/3. runOnce는 DB의 다른 학원도 처리하므로 검증은 이 테스트 학원의 행만 본다. 학원
 * created_at은 2026-11-01 00:00 UTC(한국 11/1)로 지정 — 기본값(DB 지금 시각)이면 창이 빈다.
 */
@IntegrationTest
@Transactional
class UsageDailyJobTest {

    static final Instant NOW = Instant.parse("2026-12-03T16:10:00Z");
    static final LocalDate YESTERDAY = LocalDate.of(2026, 12, 3);

    /** 한국 날짜 day의 hour시 */
    static Instant kst(LocalDate day, int hour) {
        return day.atTime(hour, 0).atZone(UsageDailyJob.SEOUL).toInstant();
    }

    @Autowired
    UsageDailyJob job;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long otherAcademyId;
    Map<String, Long> tracks;

    @BeforeEach
    void setUp() {
        clock.set(NOW);
        data = new TestData(jdbc);
        academyId = academyCreated("일별 학원", LocalDateTime.of(2026, 11, 1, 0, 0));
        otherAcademyId = data.academy("일별 다른 학원");
        tracks = data.lessonContent("L2-B1-05", 1, 1, List.of("us_w", "us_m"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private long academyCreated(String name, LocalDateTime createdAtUtc) {
        long id = data.academy(name);
        jdbc.update("update academy set created_at = ? where id = ?", createdAtUtc, id);
        return id;
    }

    private Map<String, Object> row(long academy, LocalDate day) {
        return jdbc.queryForMap(
                "select enrolled_students, listened_students, listened_tracks, completed_lessons"
                        + " from usage_daily where academy_id = ? and usage_date = ?",
                academy,
                day);
    }

    private int rows(long academy) {
        return jdbc.queryForObject("select count(*) from usage_daily where academy_id = ?", Integer.class, academy);
    }

    @Test
    void 어제_값과_집계_대상_학생_수를_저장한다() {
        UsageFixtures.Enrolled cases = UsageFixtures.enrolledCases(data, jdbc, academyId, otherAcademyId);
        long one = cases.counted().get(0);
        long two = cases.counted().get(1);
        UsageFixtures.heard(jdbc, one, tracks.get("p1:us_w"), kst(YESTERDAY, 10));
        UsageFixtures.heard(jdbc, one, tracks.get("p1:us_w"), kst(YESTERDAY, 11));
        UsageFixtures.heard(jdbc, two, tracks.get("p1:us_m"), kst(YESTERDAY, 23));
        UsageFixtures.completed(jdbc, two, data.lessonId("L2-B1-05"), kst(YESTERDAY, 0));
        // 다른 학원 학생의 같은 날 기록은 섞이지 않아야 한다(학생 범위는 auth가 만든 이 학원 묶음)
        long stranger = data.student(otherAcademyId, "다른 학원 학생");
        UsageFixtures.heard(jdbc, stranger, tracks.get("p1:us_w"), kst(YESTERDAY, 10));
        UsageFixtures.completed(jdbc, stranger, data.lessonId("L2-B1-05"), kst(YESTERDAY, 9));

        job.runOnce();

        assertThat(row(academyId, YESTERDAY))
                .containsEntry("enrolled_students", UsageFixtures.ENROLLED)
                .containsEntry("listened_students", 2)
                .containsEntry("listened_tracks", 2)
                .containsEntry("completed_lessons", 1);
        // 뷰 usage_today와 같은 기준(집계 대상은 날짜와 무관한 지금의 소속)
        assertThat(jdbc.queryForObject(
                        "select enrolled_students from usage_today where academy_id = ?", Integer.class, academyId))
                .isEqualTo(UsageFixtures.ENROLLED);
    }

    @Test
    void 창_31일을_모두_저장하고_더_오래된_날은_enrolled_students가_NULL() {
        job.runOnce();

        assertThat(rows(academyId)).isEqualTo(31);
        assertThat(row(academyId, LocalDate.of(2026, 11, 3))).containsEntry("enrolled_students", null);
        assertThat(row(academyId, LocalDate.of(2026, 12, 2))).containsEntry("enrolled_students", null);
        assertThat(row(academyId, YESTERDAY)).containsEntry("enrolled_students", 0);
    }

    @Test
    void 기록이_없는_날은_0으로_저장() {
        long student = data.student(academyId, "가");
        UsageFixtures.heard(jdbc, student, tracks.get("p1:us_w"), kst(YESTERDAY, 9));

        job.runOnce();

        assertThat(row(academyId, LocalDate.of(2026, 12, 2)))
                .containsEntry("listened_students", 0)
                .containsEntry("listened_tracks", 0)
                .containsEntry("completed_lessons", 0);
    }

    @Test
    void 퇴원_비활성_학생의_기록도_일별_값에_센다() {
        UsageFixtures.Enrolled cases = UsageFixtures.enrolledCases(data, jdbc, academyId, otherAcademyId);
        LocalDate day = LocalDate.of(2026, 12, 2);
        UsageFixtures.heard(jdbc, cases.left(), tracks.get("p1:us_w"), kst(day, 15));
        UsageFixtures.heard(jdbc, cases.inactive(), tracks.get("p1:us_w"), kst(day, 15));
        UsageFixtures.completed(jdbc, cases.inactive(), data.lessonId("L2-B1-05"), kst(day, 16));

        job.runOnce();

        assertThat(row(academyId, day))
                .containsEntry("listened_students", 2)
                .containsEntry("listened_tracks", 2)
                .containsEntry("completed_lessons", 1);
    }

    @Test
    void 이미_저장한_날은_다시_계산하지_않는다() {
        jdbc.update(
                "insert into usage_daily (academy_id, usage_date, enrolled_students, listened_students,"
                        + " listened_tracks, completed_lessons) values (?, ?, 99, 99, 99, 99)",
                academyId,
                YESTERDAY);
        long student = data.student(academyId, "가");
        UsageFixtures.heard(jdbc, student, tracks.get("p1:us_w"), kst(YESTERDAY, 9));

        job.runOnce();

        assertThat(row(academyId, YESTERDAY)).containsEntry("listened_students", 99);
        assertThat(rows(academyId)).isEqualTo(31);
    }

    @Test
    void 정지된_학원도_생성일부터_저장한다() {
        // 2026-11-29 16:00 UTC = 한국 11/30 01:00 → 11/30~12/3
        long suspended = academyCreated("정지 학원", LocalDateTime.of(2026, 11, 29, 16, 0));
        jdbc.update("update academy set status = 'suspended' where id = ?", suspended);

        job.runOnce();

        assertThat(rows(suspended)).isEqualTo(4);
        assertThat(jdbc.queryForObject(
                        "select min(usage_date) from usage_daily where academy_id = ?", LocalDate.class, suspended))
                .isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void 학생이_없는_학원은_0() {
        job.runOnce();

        assertThat(row(academyId, YESTERDAY))
                .containsEntry("enrolled_students", 0)
                .containsEntry("listened_students", 0)
                .containsEntry("listened_tracks", 0)
                .containsEntry("completed_lessons", 0);
    }
}
