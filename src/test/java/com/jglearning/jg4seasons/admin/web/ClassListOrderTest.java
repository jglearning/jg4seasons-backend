package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 반 목록은 모두 정한 순서(class.sort_order, 같으면 id — ADR 0061). 반을 가·나·다 순으로 만들고(id 오름차순) 순서 값을 3·1·2로 두면 어느 목록이든 나·다·가.
 * 교사는 가·나만 맡는다
 */
@IntegrationTest
@Transactional
class ClassListOrderTest {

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
    long adminId;
    long teacherId;
    long ga;
    long na;
    long da;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-10T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("순서 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        ga = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        na = data.clazz(academyId, "L2-B1", "나반", TestData.uniqueAccessCode(), "active");
        da = data.clazz(academyId, "L2-B1", "다반", TestData.uniqueAccessCode(), "active");
        data.sortOrder(ga, 3);
        data.sortOrder(na, 1);
        data.sortOrder(da, 2);
        data.assignTeacher(ga, teacherId);
        data.assignTeacher(na, teacherId);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 관리자_반_목록은_정한_순서() {
        assertThat(ids(get("/api/v1/admin/classes", admin()), "$.items[*].id")).containsExactly(na, da, ga);
        assertThat(ids(get("/api/v1/admin/classes?status=active", admin()), "$.items[*].id"))
                .containsExactly(na, da, ga);
    }

    @Test
    void 교사가_보는_관리자_반_목록도_담당_반을_정한_순서로() {
        assertThat(ids(get("/api/v1/admin/classes", teacher()), "$.items[*].id"))
                .containsExactly(na, ga);
    }

    @Test
    void 반_고르기는_정한_순서() {
        assertThat(ids(get("/api/v1/admin/classes/options", teacher()), "$.items[*].id"))
                .containsExactly(na, da, ga);
    }

    @Test
    void 교사_반_목록은_정한_순서() {
        assertThat(ids(get("/api/v1/teacher/classes", admin()), "$.items[*].id"))
                .containsExactly(na, da, ga);
        assertThat(ids(get("/api/v1/teacher/classes", teacher()), "$.items[*].id"))
                .containsExactly(na, ga);
    }

    @Test
    void 현황의_반은_정한_순서() {
        assertThat(ids(get("/api/v1/admin/dashboard", admin()), "$.classes[*].id"))
                .containsExactly(na, da, ga);
    }

    @Test
    void 교사_계정의_classIds는_정한_순서() {
        assertThat(ids(get("/api/v1/admin/teachers", admin()), "$.items[?(@.id == " + teacherId + ")].classIds[*]"))
                .containsExactly(na, ga);
    }

    @Test
    void 운영자_단어시험_설정의_반도_정한_순서() {
        long operatorId = data.operator("운영자");

        MvcTestResult result = get(
                "/api/v1/system/academies/" + academyId + "/word-test",
                new Cookie[] {cookies.operatorAccess(operatorId)});

        assertThat(ids(result, "$.classes[*].id")).containsExactly(na, da, ga);
    }

    @Test
    void 순서_값이_같으면_id_순() {
        data.sortOrder(ga, 7);
        data.sortOrder(na, 7);
        data.sortOrder(da, 7);

        assertThat(ids(get("/api/v1/admin/classes", admin()), "$.items[*].id")).containsExactly(ga, na, da);
        assertThat(ids(get("/api/v1/teacher/classes", teacher()), "$.items[*].id"))
                .containsExactly(ga, na);
        assertThat(ids(get("/api/v1/admin/teachers", admin()), "$.items[?(@.id == " + teacherId + ")].classIds[*]"))
                .containsExactly(ga, na);
    }

    private Cookie[] admin() {
        return new Cookie[] {cookies.access(adminId, UserRole.ADMIN, academyId)};
    }

    private Cookie[] teacher() {
        return new Cookie[] {cookies.access(teacherId, UserRole.TEACHER, academyId)};
    }

    private MvcTestResult get(String uri, Cookie[] as) {
        return mvc.get().uri(uri).cookie(as).exchange();
    }

    private static List<Long> ids(MvcTestResult result, String path) {
        assertThat(result).hasStatusOk();
        try {
            List<Number> found = JsonPath.read(result.getResponse().getContentAsString(), path);
            return found.stream().map(Number::longValue).toList();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
