package com.jglearning.jg4seasons.system.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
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
 * 실제로 커밋되는 단어시험 설정 동시 PUT(#142 계획 검토 2, CLAUDE.md §11). 설정은 읽고 고쳐 쓰고 감사 before도 읽으므로, 학원 행 잠금으로 줄을 서야 두 번째 감사의
 * before가 첫 번째의 after가 된다 — 줄을 세우지 않으면 둘 다 잠금 전 값을 before로 남긴다. 학원을 바꿔 여러 번. 넣은 행은 끝에 지운다.
 */
@IntegrationTest
class SystemWordTestSettingsCommitTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    TestData data;
    long operatorId;
    List<Long> academyIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        operatorId = data.operator("커밋 운영자");
    }

    @AfterEach
    void cleanUp() {
        for (long academyId : academyIds) {
            jdbc.update("delete from audit_log where academy_id = ?", academyId);
            jdbc.update("delete from `class` where academy_id = ?", academyId);
            jdbc.update("delete from academy where id = ?", academyId);
        }
        jdbc.update("delete from `user` where id = ?", operatorId);
    }

    @Test
    void 동시_PUT_두_건은_줄_서고_감사가_이어진다() throws Exception {
        for (int round = 0; round < 5; round++) {
            long academyId = data.academy("동시 설정 학원 " + round);
            academyIds.add(academyId);
            long classA = data.clazz(academyId, "L2-B1", "A반", TestData.uniqueAccessCode(), "active");
            long classB = data.clazz(academyId, "L2-B1", "B반", TestData.uniqueAccessCode(), "active");

            List<Integer> statuses = together(put(academyId, classA), put(academyId, classB));

            String as = "회차 " + round;
            assertThat(statuses).as(as).containsExactly(200, 200);
            List<String> befores = audits(academyId, "$.before");
            List<String> afters = audits(academyId, "$.after");
            assertThat(befores).as(as + " 감사 2행").hasSize(2);
            assertThat(befores.get(1)).as(as + " 두 번째 before = 첫 번째 after").isEqualTo(afters.get(0));
            assertThat(jdbc.queryForObject(
                            "select json_extract(settings, '$.wordTest.classIds') from academy where id = ?",
                            String.class,
                            academyId))
                    .as(as + " 마지막 값 = 늦게 쓴 쪽")
                    .isEqualTo(jdbc.queryForObject(
                            "select json_extract(detail, '$.after.classIds') from audit_log where academy_id = ?"
                                    + " and action = 'WORD_TEST_SETTINGS_SET' order by id desc limit 1",
                            String.class,
                            academyId));
        }
    }

    private Callable<Integer> put(long academyId, long classId) {
        return () -> mvc.put()
                .uri("/api/v1/system/academies/" + academyId + "/word-test")
                .cookie(cookies.operatorAccess(operatorId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classId + "]}")
                .exchange()
                .getResponse()
                .getStatus();
    }

    private List<String> audits(long academyId, String path) {
        return jdbc.queryForList(
                "select cast(json_extract(detail, ?) as char) from audit_log where academy_id = ?"
                        + " and action = 'WORD_TEST_SETTINGS_SET' order by id",
                String.class,
                path,
                academyId);
    }

    private static List<Integer> together(Callable<Integer> first, Callable<Integer> second) throws Exception {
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
