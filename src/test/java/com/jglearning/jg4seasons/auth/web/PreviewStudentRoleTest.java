package com.jglearning.jg4seasons.auth.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/** 미리보기 학생 역할(ADR 0047, #112): 학생 경로는 열리고 교사 경로는 403, 응답 role은 student. */
@IntegrationTest
@Transactional
class PreviewStudentRoleTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    TokenIssuer tokens;

    long academyId;
    long previewId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("미리보기 학원");
        previewId = data.previewStudent(academyId);
    }

    private Cookie access() {
        return cookies.access(previewId, UserRole.PREVIEW_STUDENT, academyId);
    }

    @Test
    void 미리보기_학생은_학생_경로를_연다() {
        assertThat(mvc.get().uri("/api/v1/me/settings").cookie(access()).exchange())
                .hasStatusOk();
    }

    @Test
    void 미리보기_학생은_교사_경로에서_403() {
        assertThat(mvc.get().uri("/api/v1/teacher/classes").cookie(access()).exchange())
                .hasStatus(403);
    }

    @Test
    void 미리보기_학생은_관리자_운영자_경로에서_403() {
        assertThat(mvc.get().uri("/api/v1/admin/dashboard").cookie(access()).exchange())
                .hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/system/academies").cookie(access()).exchange())
                .hasStatus(403);
    }

    @Test
    void 미리보기_학생의_me는_student이고_preview_true() {
        MvcTestResult me = mvc.get().uri("/api/v1/me").cookie(access()).exchange();

        assertThat(me).hasStatusOk().bodyJson().extractingPath("$.role").isEqualTo("student");
        assertThat(me).bodyJson().extractingPath("$.preview").isEqualTo(true);
    }

    @Test
    void 실제_학생의_me는_preview_false() {
        long studentId = new TestData(jdbc).student(academyId, "김학생");

        assertThat(mvc.get()
                        .uri("/api/v1/me")
                        .cookie(cookies.studentAccess(studentId, academyId))
                        .exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.preview")
                .isEqualTo(false);
    }

    @Test
    void 미리보기_학생의_refresh_응답은_student이고_preview_true() {
        String refresh = tokens.issue(previewId, UserRole.PREVIEW_STUDENT, academyId, "test")
                .refresh();
        assertThat(mvc.post()
                        .uri("/api/v1/auth/refresh")
                        .cookie(new Cookie("refresh", refresh))
                        .exchange())
                .hasStatusOk()
                .bodyJson()
                .satisfies(body -> {
                    assertThat(body).extractingPath("$.role").isEqualTo("student");
                    assertThat(body).extractingPath("$.preview").isEqualTo(true);
                });
    }

    @Test
    void 미리보기_학생은_설정을_저장한다() {
        assertThat(mvc.patch()
                        .uri("/api/v1/me/settings")
                        .cookie(access(), AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"voice\":\"uk_m\"}")
                        .exchange())
                .hasStatusOk();
        assertThat(mvc.get().uri("/api/v1/me/settings").cookie(access()).exchange())
                .bodyJson()
                .extractingPath("$.voice")
                .isEqualTo("uk_m");
    }
}
