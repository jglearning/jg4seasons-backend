package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5.1 반 순서 변경 PUT /admin/classes/order(ADR 0061). 관리자만, 보낸 순서대로 1부터·빠진 반은 뒤에, 다른 학원 반이 섞이면 404이고 그대로. 반은 가·나·다
 * (순서 값 10·20·30)
 */
@IntegrationTest
@Transactional
class ClassOrderApiTest {

    static final String URL = "/api/v1/admin/classes/order";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    EntityManager entityManager;

    TestData data;
    long academyId;
    long adminId;
    long teacherId;
    long ga;
    long na;
    long da;
    long otherClass;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-10T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("순서 변경 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        ga = orderedClass(academyId, "가반", 10);
        na = orderedClass(academyId, "나반", 20);
        da = orderedClass(academyId, "다반", 30);
        data.assignTeacher(ga, teacherId);
        data.assignTeacher(da, teacherId);
        otherClass = orderedClass(data.academy("다른 학원"), "라반", 5);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 관리자가_순서를_바꾸면_204이고_목록들이_그_순서() {
        MvcTestResult result = put(admin(), ids(da, ga, na));

        assertThat(result).hasStatus(204);
        assertThat(result.getResponse().getContentLength()).isZero();
        assertThat(sortOrders()).containsExactly(2, 3, 1);
        assertThat(listed("/api/v1/admin/classes", admin(), "$.items[*].id")).containsExactly(da, ga, na);
        assertThat(listed("/api/v1/admin/classes/options", admin(), "$.items[*].id"))
                .containsExactly(da, ga, na);
        assertThat(listed("/api/v1/teacher/classes", admin(), "$.items[*].id")).containsExactly(da, ga, na);
        assertThat(listed("/api/v1/teacher/classes", teacher(), "$.items[*].id"))
                .containsExactly(da, ga);
        assertThat(listed("/api/v1/admin/dashboard", admin(), "$.classes[*].id"))
                .containsExactly(da, ga, na);
        assertThat(listed("/api/v1/admin/teachers", admin(), "$.items[?(@.id == " + teacherId + ")].classIds[*]"))
                .containsExactly(da, ga);
    }

    @Test
    void 빠진_반은_보낸_반_뒤에_지금_순서대로() {
        assertThat(put(admin(), ids(da))).hasStatus(204);

        assertThat(sortOrders()).containsExactly(2, 3, 1);
    }

    @Test
    void 같은_순서를_다시_보내도_204() {
        assertThat(put(admin(), ids(na, ga, da))).hasStatus(204);
        assertThat(put(admin(), ids(na, ga, da))).hasStatus(204);

        assertThat(sortOrders()).containsExactly(2, 1, 3);
    }

    @Test
    void 순서를_바꾼_뒤_만든_반은_맨_뒤() throws Exception {
        assertThat(put(admin(), ids(da, na, ga))).hasStatus(204);

        MvcTestResult created = mvc.post()
                .uri("/api/v1/admin/classes")
                .cookie(admin())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"마반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\",\"weekdays\":[1,3],"
                        + "\"teacherIds\":[]}")
                .exchange();

        assertThat(created).hasStatus(201);
        long added = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
        assertThat(listed("/api/v1/admin/classes", admin(), "$.items[*].id")).containsExactly(da, na, ga, added);
    }

    @Test
    void 교사는_403이고_그대로() {
        MvcTestResult result = put(teacher(), ids(da, ga));

        assertThat(result).hasStatus(403);
        assertThat(sortOrders()).containsExactly(10, 20, 30);
    }

    @Test
    void X_CSRF가_없으면_403() {
        MvcTestResult result = mvc.put()
                .uri(URL)
                .cookie(cookies.access(adminId, UserRole.ADMIN, academyId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(ids(da, ga, na))
                .exchange();

        assertThat(result).hasStatus(403);
        assertThat(sortOrders()).containsExactly(10, 20, 30);
    }

    @Test
    void 로그인_없으면_401() {
        // CSRF 검사가 인증보다 먼저라 csrf 짝은 보낸다(없으면 403)
        MvcTestResult result = mvc.put()
                .uri(URL)
                .cookie(AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(ids(da, ga, na))
                .exchange();

        assertThat(result).hasStatus(401);
    }

    @Test
    void 비활성_관리자의_남은_access는_401이고_그대로() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", adminId);

        MvcTestResult result = put(admin(), ids(da, ga, na));

        assertThat(result).hasStatus(401);
        assertThat(sortOrders()).containsExactly(10, 20, 30);
    }

    @Test
    void 다른_학원_반이나_없는_반_id면_404이고_순서는_그대로() {
        for (String body : List.of(ids(da, otherClass, ga), ids(da, 999_999_999L))) {
            MvcTestResult result = put(admin(), body);

            assertThat(result).as(body).hasStatus(404);
            assertThat(result).as(body).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        }

        assertThat(sortOrders()).containsExactly(10, 20, 30);
        assertThat(data.sortOrderOf(otherClass)).isEqualTo(5);
    }

    @Test
    void 본문이_잘못되면_400이고_순서는_그대로() {
        String tooMany = "{\"classIds\":["
                + LongStream.rangeClosed(1, 1001).mapToObj(Long::toString).collect(Collectors.joining(",")) + "]}";
        // 본문 → 오류가 가리키는 칸
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("{}", "classIds");
        bad.put("{\"classIds\":null}", "classIds");
        bad.put("{\"classIds\":[]}", "classIds");
        bad.put(tooMany, "classIds");
        bad.put(ids(da, ga, da), "classIds");
        bad.put(ids(da, 999_999_999L, da), "classIds");
        bad.put("{\"classIds\":[" + da + ",null]}", "classIds[1]");
        bad.put("{\"classIds\":[\"" + da + "\"]}", "classIds[0]");
        bad.put("{\"classIds\":[1.5]}", "classIds[0]");
        bad.put("{\"classIds\":[" + da + "],\"order\":1}", "order");
        for (Map.Entry<String, String> entry : bad.entrySet()) {
            String body = entry.getKey();
            String label = body.length() > 80 ? body.substring(0, 80) : body;
            MvcTestResult result = put(admin(), body);

            assertThat(result).as(label).hasStatus(400);
            assertThat(result).as(label).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
            assertThat(result)
                    .as(label)
                    .bodyJson()
                    .extractingPath("$.errors[0].field")
                    .isEqualTo(entry.getValue());
        }

        assertThat(sortOrders()).containsExactly(10, 20, 30);
    }

    @Test
    void 반을_1000개_보내도_된다() {
        // 상한 경계: 형식 검사는 통과하고(400 아님) 그 학원 반이 아닌 id라 404
        String max = "{\"classIds\":["
                + LongStream.rangeClosed(900_000_001L, 900_001_000L)
                        .mapToObj(Long::toString)
                        .collect(Collectors.joining(","))
                + "]}";

        assertThat(put(admin(), max)).hasStatus(404);
    }

    @Test
    void 감사_로그를_남기지_않는다() {
        assertThat(put(admin(), ids(da, ga, na))).hasStatus(204);

        entityManager.flush();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where academy_id = ?", Integer.class, academyId))
                .isZero();
    }

    private long orderedClass(long academy, String name, int sortOrder) {
        long id = data.clazz(academy, "L2-B1", name, TestData.uniqueAccessCode(), "active");
        data.sortOrder(id, sortOrder);
        return id;
    }

    /** 가·나·다 반의 순서 값 */
    private List<Integer> sortOrders() {
        entityManager.flush();
        entityManager.clear();
        return List.of(data.sortOrderOf(ga), data.sortOrderOf(na), data.sortOrderOf(da));
    }

    private static String ids(long... classIds) {
        return "{\"classIds\":["
                + LongStream.of(classIds).mapToObj(Long::toString).collect(Collectors.joining(",")) + "]}";
    }

    private Cookie[] admin() {
        return new Cookie[] {cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf()};
    }

    private Cookie[] teacher() {
        return new Cookie[] {cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf()};
    }

    private MvcTestResult put(Cookie[] as, String body) {
        return mvc.put()
                .uri(URL)
                .cookie(as)
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private List<Long> listed(String uri, Cookie[] as, String path) {
        entityManager.flush();
        entityManager.clear();
        MvcTestResult result = mvc.get().uri(uri).cookie(as).exchange();
        assertThat(result).hasStatusOk();
        try {
            List<Number> found = JsonPath.read(result.getResponse().getContentAsString(), path);
            return found.stream().map(Number::longValue).toList();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
