package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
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
 * 실제로 커밋되는 동시 퇴원(ADR 0057). 서로 다른 관리자가 같은 학생을 동시에 퇴원시켜도 감사는 1행이고 퇴원 칸은 그 한 요청의 값. 학원 잠금·행 잠금이 이미 줄
 * 세우므로 회귀 테스트. 넣은 데이터는 끝에 지운다(퇴원 칸을 비우지 않고 audit_log → enrollment → user 순서로 지워지는지도 함께 확인)
 */
@IntegrationTest
class StudentWithdrawConcurrencyCommitTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long firstAdmin;
    long secondAdmin;
    long studentId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("동시 퇴원 학원");
        firstAdmin = data.staff(academyId, "가관리자", "admin");
        secondAdmin = data.staff(academyId, "나관리자", "admin");
        long classId = data.clazz(academyId, "L2-B1", "가 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from audit_log where academy_id = ?", academyId);
        jdbc.update(
                "delete from enrollment where class_id in (select id from (select id from `class` where academy_id = ?) c)",
                academyId);
        jdbc.update("delete from `class` where academy_id = ?", academyId);
        jdbc.update(
                "delete from refresh_token where user_id in (select id from (select id from `user` where academy_id = ?) u)",
                academyId);
        jdbc.update(
                "delete from auth_identity where user_id in (select id from (select id from `user` where academy_id = ?) u)",
                academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 같은_학생_동시_퇴원_2건은_감사_1행_시각_하나() throws Exception {
        long[] actors = {firstAdmin, secondAdmin};

        List<Integer> statuses = concurrently(2, i -> () -> withdraw(actors[i]));

        assertThat(statuses).containsOnly(200);
        assertThat(jdbc.queryForObject(
                        "select count(*) from audit_log where academy_id = ? and action = 'STUDENT_DEACTIVATE'"
                                + " and target_id = ?",
                        Integer.class,
                        academyId,
                        studentId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from `user` u join audit_log a on a.target_id = u.id"
                                + " and a.action = 'STUDENT_DEACTIVATE' and a.actor_id = u.deactivated_by"
                                + " and a.created_at = u.deactivated_at where u.id = ?",
                        Integer.class,
                        studentId))
                .as("칸 값 = 감사를 남긴 그 요청의 값")
                .isEqualTo(1);
    }

    private int withdraw(long actorId) {
        return mvc.patch()
                .uri("/api/v1/admin/students/" + studentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"inactive\"}")
                .cookie(cookies.access(actorId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange()
                .getResponse()
                .getStatus();
    }

    interface Task {
        Callable<Integer> make(int index);
    }

    private static List<Integer> concurrently(int count, Task task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch ready = new CountDownLatch(count);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Callable<Integer> call = task.make(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            ready.await();
            go.countDown();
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
