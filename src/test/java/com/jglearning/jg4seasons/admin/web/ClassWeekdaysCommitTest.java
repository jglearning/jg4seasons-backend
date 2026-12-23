package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 실제로 커밋되는 요일 변경과 휴강의 동시 요청(ADR 0059, CLAUDE.md §11). 둘 다 반 행 잠금으로 줄을 서므로 어느 쪽이 먼저든 둘 다 반영되고, 끝난 뒤 수업 행은 모두 새
 * 요일이다: 휴강이 먼저면 요일 변경이 민 행까지 다시 놓고, 요일 변경이 먼저면 휴강 밀기가 잠금 뒤에 읽은 새 요일로 민다. 줄을 세우지 않거나 옛 요일로 밀면 화·목 행이 남는다.
 * 반을 바꿔 여러 번. 넣은 행은 끝에 지운다.
 */
@IntegrationTest
class ClassWeekdaysCommitTest {

    static final Instant NOON_KST = Instant.parse("2026-11-10T03:00:00Z");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long teacherId;
    List<Long> classIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        clock.set(NOON_KST);
        data = new TestData(jdbc);
        academyId = data.academy("요일 변경 커밋 학원");
        data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "김교사", "teacher");
    }

    @AfterEach
    void cleanUp() {
        clock.reset();
        for (long classId : classIds) {
            jdbc.update("delete from class_session where class_id = ?", classId);
            jdbc.update("delete from class_teacher where class_id = ?", classId);
            jdbc.update("delete from `class` where id = ?", classId);
        }
        jdbc.update("delete from audit_log where academy_id = ?", academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 요일_변경과_휴강이_동시에_와도_둘_다_반영() throws Exception {
        for (int round = 1; round <= 5; round++) {
            long classId = data.clazz(academyId, "L2-B1", "요일 커밋 반 " + round, TestData.uniqueAccessCode(), "active");
            classIds.add(classId);
            data.assignTeacher(classId, teacherId);
            // 수업 요일 화·목: 11-10 · 11-12 · 11-17 · 11-19
            data.session(classId, 1, "L2-B1-01", LocalDate.of(2026, 11, 10), "scheduled");
            data.session(classId, 2, "L2-B1-02", LocalDate.of(2026, 11, 12), "scheduled");
            data.session(classId, 3, "L2-B1-03", LocalDate.of(2026, 11, 17), "scheduled");
            data.session(classId, 4, "L2-B1-04", LocalDate.of(2026, 11, 19), "scheduled");

            List<Integer> statuses = together(changeWeekdays(classId), cancel(classId, 4));

            String as = "round " + round;
            assertThat(statuses).as(as).containsExactly(200, 200);
            assertThat(jdbc.queryForObject("select weekdays from `class` where id = ?", String.class, classId))
                    .as(as)
                    .isEqualTo("0010100");
            assertThat(jdbc.queryForObject(
                            "select count(*) from class_session where class_id = ? and status = 'cancelled'",
                            Integer.class,
                            classId))
                    .as(as + " 휴강 반영")
                    .isEqualTo(1);
            List<LocalDate> held = jdbc.queryForList(
                    "select scheduled_date from class_session where class_id = ? and status <> 'cancelled'"
                            + " order by seq",
                    LocalDate.class,
                    classId);
            assertThat(held).as(as + " 수업 행 수는 그대로").hasSize(4);
            assertThat(held).as(as + " 날짜가 겹치지 않고 순서대로").isSorted().doesNotHaveDuplicates();
            assertThat(held.stream().map(LocalDate::getDayOfWeek))
                    .as(as + " 수업 행은 모두 새 요일: " + held)
                    .containsOnly(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY);
            assertThat(jdbc.queryForList(
                            "select seq from class_session where class_id = ? order by seq", Integer.class, classId))
                    .as(as + " seq는 1부터 빈틈없이")
                    .containsExactly(1, 2, 3, 4, 5);
        }
    }

    private Callable<Integer> changeWeekdays(long classId) {
        return () -> mvc.put()
                .uri("/api/v1/admin/classes/" + classId + "/weekdays")
                // 교사 계정: 범위 확인이 담당 반을 일반 읽기로 먼저 읽어 스냅숏이 일찍 시작된다(관리자보다 겹침이 넓다)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"weekdays\":[3,5],\"fromDate\":\"2026-11-10\"}")
                .exchange()
                .getResponse()
                .getStatus();
    }

    private Callable<Integer> cancel(long classId, int seq) {
        return () -> mvc.post()
                .uri("/api/v1/teacher/classes/" + classId + "/sessions/" + seq + "/cancel")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftFollowing\":true}")
                .exchange()
                .getResponse()
                .getStatus();
    }

    private List<Integer> together(Callable<Integer> first, Callable<Integer> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
