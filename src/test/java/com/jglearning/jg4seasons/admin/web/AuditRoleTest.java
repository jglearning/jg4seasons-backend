package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.NewStudent;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기존 감사의 행위자 역할(ADR 0056): 요청 때 DB의 지금 역할을 detail role에. via는 경로 뜻 그대로(관리자가 교사 경로로 보면 via=teacher·role=admin).
 * 관리자 경로의 교사 행위자(role=teacher)는 교사에게 경로를 연 뒤의 테스트에서
 */
@IntegrationTest
@Transactional
class AuditRoleTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager entityManager;

    @Autowired
    StudentAccounts students;

    TestData data;
    long academyId;
    long adminId;
    long classId;
    long otherClassId;
    long studentId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("역할 감사 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        classId = data.clazz(academyId, "L2-B1", "역할 A반", TestData.uniqueAccessCode(), "active");
        otherClassId = data.clazz(academyId, "L2-B1", "역할 B반", TestData.uniqueAccessCode(), "active");
        IssuedCode issued = students.create(academyId, List.of(new NewStudent("가나", null, null, "2468")))
                .get(0);
        entityManager.flush();
        studentId = issued.studentId();
        data.enroll(classId, studentId);
    }

    // 관리자 경로

    @Test
    void 관리자_카드_보기는_via_admin_role_admin() {
        assertThat(send(mvc.get().uri("/api/v1/admin/classes/" + classId + "/students/personal-codes"), null))
                .hasStatusOk();

        String detail = detailOf("PERSONAL_CODE_VIEW");
        assertThat(JsonPath.<String>read(detail, "$.via")).isEqualTo("admin");
        assertThat(JsonPath.<String>read(detail, "$.role")).isEqualTo("admin");
    }

    @Test
    void 관리자_여러_명_재발급은_role_admin() {
        assertThat(send(
                        mvc.post().uri("/api/v1/admin/classes/" + classId + "/students/personal-codes/regenerate"),
                        "{\"studentIds\":[" + studentId + "]}"))
                .hasStatusOk();

        assertThat(JsonPath.<String>read(detailOf("PERSONAL_CODE_REGENERATE"), "$.role"))
                .isEqualTo("admin");
    }

    @Test
    void 관리자_퇴원은_role_admin() {
        assertThat(send(mvc.patch().uri("/api/v1/admin/students/" + studentId), "{\"status\":\"inactive\"}"))
                .hasStatusOk();

        assertThat(JsonPath.<String>read(detailOf("STUDENT_DEACTIVATE"), "$.role"))
                .isEqualTo("admin");
    }

    @Test
    void 관리자_되살리기는_role_admin() {
        assertThat(send(mvc.patch().uri("/api/v1/admin/students/" + studentId), "{\"status\":\"inactive\"}"))
                .hasStatusOk();
        assertThat(send(mvc.patch().uri("/api/v1/admin/students/" + studentId), "{\"status\":\"active\"}"))
                .hasStatusOk();

        assertThat(JsonPath.<String>read(detailOf("STUDENT_REACTIVATE"), "$.role"))
                .isEqualTo("admin");
    }

    @Test
    void 관리자_이동은_role_admin() {
        assertThat(send(
                        mvc.post().uri("/api/v1/admin/students/" + studentId + "/move"),
                        "{\"toClassId\":" + otherClassId + "}"))
                .hasStatusOk();

        assertThat(JsonPath.<String>read(detailOf("STUDENT_MOVE"), "$.role")).isEqualTo("admin");
    }

    // 관리자가 교사 경로로(via는 경로 뜻)

    @Test
    void 관리자가_교사_경로로_카드를_보면_via_teacher_role_admin() {
        assertThat(send(mvc.get().uri("/api/v1/teacher/classes/" + classId + "/students/personal-codes"), null))
                .hasStatusOk();

        String detail = detailOf("PERSONAL_CODE_VIEW");
        assertThat(JsonPath.<String>read(detail, "$.via")).isEqualTo("teacher");
        assertThat(JsonPath.<String>read(detail, "$.role")).isEqualTo("admin");
    }

    @Test
    void 관리자가_교사_경로로_한_명_재발급하면_via_teacher_role_admin() {
        assertThat(send(mvc.post().uri("/api/v1/teacher/students/" + studentId + "/personal-code/regenerate"), null))
                .hasStatusOk();

        String detail = detailOf("PERSONAL_CODE_REGENERATE");
        assertThat(JsonPath.<String>read(detail, "$.via")).isEqualTo("teacher");
        assertThat(JsonPath.<String>read(detail, "$.role")).isEqualTo("admin");
    }

    // 교사가 교사 경로로(교사 경로는 지금도 교사에게 열려 있음)

    @Test
    void 교사가_교사_경로로_카드를_보면_role_teacher() {
        long teacherId = data.staff(academyId, "담당교사", "teacher");
        data.assignTeacher(classId, teacherId);

        assertThat(mvc.get()
                        .uri("/api/v1/teacher/classes/" + classId + "/students/personal-codes")
                        .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                        .exchange())
                .hasStatusOk();

        String detail = detailOf("PERSONAL_CODE_VIEW");
        assertThat(JsonPath.<String>read(detail, "$.via")).isEqualTo("teacher");
        assertThat(JsonPath.<String>read(detail, "$.role")).isEqualTo("teacher");
    }

    @Test
    void 교사가_한_명_재발급하면_role_teacher() {
        long teacherId = data.staff(academyId, "담당교사", "teacher");
        data.assignTeacher(classId, teacherId);

        assertThat(mvc.post()
                        .uri("/api/v1/teacher/students/" + studentId + "/personal-code/regenerate")
                        .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .exchange())
                .hasStatusOk();

        assertThat(JsonPath.<String>read(detailOf("PERSONAL_CODE_REGENERATE"), "$.role"))
                .isEqualTo("teacher");
    }

    private MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request, String body) {
        request.cookie(adminCookies()).header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private Cookie[] adminCookies() {
        return new Cookie[] {cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf()};
    }

    /** 그 동작의 감사 한 건의 detail(두 건 이상이면 queryForObject가 실패) */
    private String detailOf(String action) {
        entityManager.flush();
        return jdbc.queryForObject(
                "select detail from audit_log where academy_id = ? and action = ?", String.class, academyId, action);
    }
}
