package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.io.UnsupportedEncodingException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 고르기 목록(ADR 0056): 이동 대상 반·담당 교사를 고를 때 쓰는 학원 전체 목록. 교사에게도 담당과 무관하게 학원 전체 — 대신 학생·가입 코드가 나가지 않게 칸을 줄인다
 */
@IntegrationTest
@Transactional
class AdminOptionsTest {

    static final String CLASS_OPTIONS = "/api/v1/admin/classes/options";
    static final String TEACHER_OPTIONS = "/api/v1/admin/teachers/options";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    TestData data;
    long academyId;
    long adminId;
    long teacherId;
    long taughtClass;
    long otherClass;
    long finishedClass;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("고르기 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        taughtClass = data.clazz(academyId, "L2-B1", "고르기 A반", TestData.uniqueAccessCode(), "active");
        otherClass = data.clazz(academyId, "L2-B1", "고르기 B반", TestData.uniqueAccessCode(), "active");
        finishedClass = data.clazz(academyId, "L2-B1", "고르기 끝난 반", TestData.uniqueAccessCode(), "finished");
        data.assignTeacher(taughtClass, teacherId);
    }

    // 반 고르기

    @Test
    void 교사의_반_고르기는_학원의_진행_중_반_전부_담당_아닌_반도() {
        long elsewhere = data.academy("다른 학원");
        data.clazz(elsewhere, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");

        MvcTestResult result = get(CLASS_OPTIONS, teacherId, UserRole.TEACHER);

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.items[*].id"))
                .containsExactly((int) taughtClass, (int) otherClass);
    }

    @Test
    void 반_고르기_칸은_id_name_level_season뿐_가입_코드_없음() {
        MvcTestResult result = get(CLASS_OPTIONS, teacherId, UserRole.TEACHER);

        Map<String, Object> first = JsonPath.read(body(result), "$.items[0]");
        assertThat(first).containsOnlyKeys("id", "name", "level", "season");
        assertThat(JsonPath.<String>read(body(result), "$.items[0].level.code")).isEqualTo("L2");
        assertThat(body(result)).doesNotContain("accessCode").doesNotContain("studentCount");
    }

    @Test
    void 관리자도_반_고르기를_본다() {
        assertThat(get(CLASS_OPTIONS, adminId, UserRole.ADMIN)).hasStatusOk();
    }

    // 교사 고르기

    @Test
    void 교사_고르기는_활성_교사와_관리자_id_name뿐() {
        long inactive = data.staff(academyId, "쉬는교사", "teacher");
        jdbc.update("update `user` set status = 'inactive' where id = ?", inactive);
        long elsewhere = data.academy("다른 학원");
        data.staff(elsewhere, "다른교사", "teacher");

        MvcTestResult result = get(TEACHER_OPTIONS, teacherId, UserRole.TEACHER);

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.items[*].id"))
                .containsExactly((int) adminId, (int) teacherId);
        Map<String, Object> first = JsonPath.read(body(result), "$.items[0]");
        assertThat(first).containsOnlyKeys("id", "name");
    }

    // 막힘

    @Test
    void 학생은_둘_다_403() {
        long studentId = data.student(academyId, "학생");

        assertThat(get(CLASS_OPTIONS, studentId, UserRole.STUDENT)).hasStatus(403);
        assertThat(get(TEACHER_OPTIONS, studentId, UserRole.STUDENT)).hasStatus(403);
    }

    @Test
    void 비활성_교사의_남은_access는_둘_다_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);

        assertThat(get(CLASS_OPTIONS, teacherId, UserRole.TEACHER)).hasStatus(401);
        assertThat(get(TEACHER_OPTIONS, teacherId, UserRole.TEACHER)).hasStatus(401);
    }

    private MvcTestResult get(String uri, long userId, UserRole role) {
        return mvc.get()
                .uri(uri)
                .cookie(cookies.access(userId, role, academyId))
                .exchange();
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
