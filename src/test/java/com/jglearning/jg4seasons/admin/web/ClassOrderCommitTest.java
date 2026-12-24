package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 실제로 커밋되는 요청에서의 반 순서 변경(ADR 0061). 순서 저장과 반 생성, 순서 저장 둘이 동시에 와도 학원 잠금으로 차례대로 실행돼 값이 겹치거나 섞이지 않는다. 반 셋은 직접 넣어
 * 순서 값이 모두 0 — API로 만들면 1·2·3이라 잠금이 없어도 새 반(4)과 겹치지 않아 경쟁이 보이지 않는다. 넣은 데이터는 끝에 지운다.
 */
@IntegrationTest
class ClassOrderCommitTest {

    static final String CLASSES = "/api/v1/admin/classes";
    static final int ROUNDS = 10;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long adminId;
    long ga;
    long na;
    long da;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("순서 커밋 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        ga = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        na = data.clazz(academyId, "L2-B1", "나반", TestData.uniqueAccessCode(), "active");
        da = data.clazz(academyId, "L2-B1", "다반", TestData.uniqueAccessCode(), "active");
    }

    @AfterEach
    void cleanUp() {
        deleteClasses("");
        jdbc.update("delete from audit_log where academy_id = ?", academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 순서_저장과_반_생성이_동시에_와도_새_반이_맨_뒤() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            startOver();

            List<Integer> statuses = together(() -> putOrder(da, ga, na), this::createClass);

            assertThat(statuses).as("round " + round).containsExactly(204, 201);
            long added = jdbc.queryForObject(
                    "select id from `class` where academy_id = ? and name = '라반'", Long.class, academyId);
            assertThat(orderedIds()).as("round " + round).containsExactly(da, ga, na, added);
            assertThat(sortOrders()).as("round " + round).containsExactly(1, 2, 3, 4);
        }
    }

    @Test
    void 서로_다른_순서_저장이_동시에_와도_둘_중_하나의_순서() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            startOver();
            // 가 1·나 2·다 3에서 시작: 한쪽은 가, 다른 쪽은 다의 값이 그대로라 UPDATE가 나가지 않는다.
            // 모두 0이면 두 요청이 세 행을 다 써서 행 잠금만으로 줄이 서고, 학원 잠금이 없어도 통과한다
            jdbc.update("update `class` set sort_order = 1 where id = ?", ga);
            jdbc.update("update `class` set sort_order = 2 where id = ?", na);
            jdbc.update("update `class` set sort_order = 3 where id = ?", da);

            List<Integer> statuses = together(() -> putOrder(ga, da, na), () -> putOrder(na, ga, da));

            assertThat(statuses).as("round " + round).containsExactly(204, 204);
            assertThat(orderedIds()).as("round " + round).isIn(List.of(ga, da, na), List.of(na, ga, da));
            assertThat(sortOrders()).as("round " + round).containsExactly(1, 2, 3);
        }
    }

    /** 가·나·다 반만 남기고 순서 값을 모두 0으로 */
    private void startOver() {
        deleteClasses(" and id not in (" + ga + "," + na + "," + da + ")");
        jdbc.update("update `class` set sort_order = 0 where academy_id = ?", academyId);
    }

    private void deleteClasses(String extraCondition) {
        String classes =
                "(select id from (select id from `class` where academy_id = " + academyId + extraCondition + ") c)";
        jdbc.update("delete from class_session where class_id in " + classes);
        jdbc.update("delete from class_teacher where class_id in " + classes);
        jdbc.update("delete from `class` where id in " + classes);
    }

    private List<Long> orderedIds() {
        return jdbc.queryForList(
                "select id from `class` where academy_id = ? order by sort_order, id", Long.class, academyId);
    }

    private List<Integer> sortOrders() {
        return jdbc.queryForList(
                "select sort_order from `class` where academy_id = ? order by sort_order, id",
                Integer.class,
                academyId);
    }

    private Cookie[] admin() {
        return new Cookie[] {cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf()};
    }

    private MvcTestResult putOrder(long... classIds) {
        StringBuilder ids = new StringBuilder();
        for (long id : classIds) {
            ids.append(ids.isEmpty() ? "" : ",").append(id);
        }
        return mvc.put()
                .uri(CLASSES + "/order")
                .cookie(admin())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classIds\":[" + ids + "]}")
                .exchange();
    }

    private MvcTestResult createClass() {
        return mvc.post()
                .uri(CLASSES)
                .cookie(admin())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"라반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\",\"weekdays\":[1,3],"
                        + "\"teacherIds\":[]}")
                .exchange();
    }

    /** 두 요청을 동시에 출발시켜 상태 코드를 돌려준다(first, second 순) */
    private List<Integer> together(Callable<MvcTestResult> first, Callable<MvcTestResult> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<MvcTestResult> call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call().getResponse().getStatus();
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
