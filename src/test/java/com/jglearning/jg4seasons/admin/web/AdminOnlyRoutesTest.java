package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교사에게 열지 않은 관리자 경로(ADR 0056): 교사 계정·현황·사용권·명단 가져오기. 교사 쿠키는 403. 본문은 유효하게 보낸다 — 검증(400)이 권한 검사보다 먼저 나면
 * 403을 보지 못한다
 */
@IntegrationTest
@Transactional
class AdminOnlyRoutesTest {

    /** 메서드 · 경로 · 본문(null = 없음) */
    record Call(HttpMethod method, String path, String body) {}

    /** 관리자 전용 경로 전부, 유효한 본문으로. classId = 그 학원 진행 중 반, teacherId = 그 학원 교사 */
    static List<Call> adminOnlyCalls(long classId, long teacherId) {
        String roster = "{\"classes\":[{\"existingClassId\":" + classId + ",\"students\":[{\"name\":\"새학생\"}]}]}";
        return List.of(
                new Call(HttpMethod.GET, "/api/v1/admin/teachers", null),
                new Call(
                        HttpMethod.POST,
                        "/api/v1/admin/teachers",
                        "{\"name\":\"새교사\",\"loginId\":\"only.admin\",\"password\":\"teacher-pass-1\",\"role\":\"teacher\","
                                + "\"classIds\":[]}"),
                new Call(HttpMethod.PATCH, "/api/v1/admin/teachers/" + teacherId, "{\"name\":\"바뀐교사\"}"),
                new Call(HttpMethod.PUT, "/api/v1/admin/classes/order", "{\"classIds\":[" + classId + "]}"),
                new Call(HttpMethod.GET, "/api/v1/admin/dashboard", null),
                new Call(HttpMethod.GET, "/api/v1/admin/students/withdrawn", null),
                new Call(HttpMethod.GET, "/api/v1/admin/licenses", null),
                new Call(HttpMethod.POST, "/api/v1/admin/roster-imports/check", roster),
                new Call(HttpMethod.POST, "/api/v1/admin/roster-imports", roster));
    }

    static MvcTestResult send(
            MockMvcTester mvc, AuthCookieSupport cookies, Call c, long userId, UserRole role, long academyId) {
        var request = mvc.method(c.method())
                .uri(c.path())
                .cookie(cookies.access(userId, role, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        if (c.body() != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(c.body());
        }
        return request.exchange();
    }

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long teacherId;
    long classId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("관리자 전용 학원");
        data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "전용 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
    }

    @Test
    void 교사는_관리자_전용_경로마다_403() {
        for (Call c : adminOnlyCalls(classId, teacherId)) {
            assertThat(send(mvc, cookies, c, teacherId, UserRole.TEACHER, academyId))
                    .as(c.method() + " " + c.path())
                    .hasStatus(403);
        }
        assertThat(jdbc.queryForObject("select name from `user` where id = ?", String.class, teacherId))
                .isEqualTo("가교사");
    }
}
