package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.admin.web.AdminOnlyRoutesTest.Call;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.api.NewStudent;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/**
 * 역할이 바뀐 직후 남은 access(최대 30분, ADR 0056 근거 표). URL 층은 토큰의 역할로, 서비스는 DB의 지금 역할로 거른다 — 서비스는 토큰이 허락한 것을 좁히기만
 * 한다.
 *
 * <ul>
 *   <li>강등(관리자 → 교사, 남은 ADMIN 토큰): 관리자 전용 경로는 401(서비스의 DB 역할 확인이 유일한 방어선)
 *   <li>승격(교사 → 관리자, 남은 TEACHER 토큰): 열린 경로는 다음 요청부터 학원 전체, 관리자 전용 경로는 토큰을 갱신할 때까지 403
 * </ul>
 */
@IntegrationTest
@Transactional
class RoleChangedTokenTest {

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
    long teacherId;
    long classId;
    long otherClass;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("역할 변경 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "가 반", TestData.uniqueAccessCode(), "active");
        otherClass = data.clazz(academyId, "L2-B1", "나 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
    }

    @Test
    void 교사로_바뀐_관리자의_남은_ADMIN_access는_관리자_전용_경로마다_401() {
        jdbc.update("update `user` set role = 'teacher' where id = ?", adminId);

        for (Call c : AdminOnlyRoutesTest.adminOnlyCalls(classId, teacherId)) {
            assertThat(AdminOnlyRoutesTest.send(mvc, cookies, c, adminId, UserRole.ADMIN, academyId))
                    .as(c.method() + " " + c.path())
                    .hasStatus(401);
        }
        assertThat(jdbc.queryForObject("select name from `user` where id = ?", String.class, teacherId))
                .isEqualTo("가교사");
        assertThat(jdbc.queryForObject(
                        "select count(*) from `user` where academy_id = ? and role = 'student'",
                        Integer.class,
                        academyId))
                .isZero();
    }

    @Test
    void 관리자로_바뀐_교사의_남은_TEACHER_access는_열린_경로에서_학원_전체() {
        long otherStudent = students.create(academyId, List.of(new NewStudent("나학생", null, null, null)))
                .get(0)
                .studentId();
        entityManager.flush();
        data.enroll(otherClass, otherStudent);
        jdbc.update("update `user` set role = 'admin' where id = ?", teacherId);

        assertThat(mvc.get()
                        .uri("/api/v1/admin/classes/" + otherClass)
                        .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                        .exchange())
                .hasStatusOk();
        assertThat(mvc.patch()
                        .uri("/api/v1/admin/students/" + otherStudent)
                        .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"바뀐이름\"}")
                        .exchange())
                .hasStatusOk();
    }

    @Test
    void 관리자로_바뀐_교사의_남은_TEACHER_access는_관리자_전용_경로에서_토큰_갱신_전까지_403() {
        jdbc.update("update `user` set role = 'admin' where id = ?", teacherId);

        for (Call c : AdminOnlyRoutesTest.adminOnlyCalls(classId, adminId)) {
            assertThat(AdminOnlyRoutesTest.send(mvc, cookies, c, teacherId, UserRole.TEACHER, academyId))
                    .as(c.method() + " " + c.path())
                    .hasStatus(403);
        }
    }
}
