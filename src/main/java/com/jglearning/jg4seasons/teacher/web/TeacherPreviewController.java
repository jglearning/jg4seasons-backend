package com.jglearning.jg4seasons.teacher.web;

import com.jglearning.jg4seasons.infra.security.Principals;
import com.jglearning.jg4seasons.teacher.PreviewEntry;
import com.jglearning.jg4seasons.teacher.PreviewStudentService;
import com.jglearning.jg4seasons.teacher.web.dto.PreviewEnterResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 4.9 미리보기 학생으로 들어가기 · 4.10 처음부터 다시(TCH-10, ADR 0047·0048). 교사(관리자 포함). */
@RestController
@RolesAllowed("TEACHER")
public class TeacherPreviewController {

    private static final String COMMON = " 교사는 진행 중 담당 반, 관리자는 학원 안 진행 중 반 — 그 밖(다른 학원·담당 아님·끝난 반)은 404이고 쿠키를 내지 않는다."
            + " 응답은 학생 로그인과 같은 모양이고 Set-Cookie로 학생 쿠키(access·refresh 2시간·csrf)를 내려 교사 쿠키를 바꿔 끼운다."
            + " 이 기기의 교사 세션(refresh)은 끊긴다(다른 기기는 그대로) — 교사 화면으로 돌아갈 때 교사 로그인 다시. 감사 로그. X-CSRF 필요";

    private final PreviewStudentService previews;

    TeacherPreviewController(PreviewStudentService previews) {
        this.previews = previews;
    }

    @Operation(
            summary = "미리보기 학생으로 들어가기",
            description = "그 사람의 그 반 미리보기 학생(없으면 만듦, 회차 전부 열림, 집계에서 빠짐)으로 학생 화면에 들어간다." + COMMON)
    @PostMapping("/api/v1/teacher/classes/{classId}/preview")
    public ResponseEntity<PreviewEnterResponse> enter(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent) {
        return respond(previews.enter(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                Principals.sessionIdOrNull(jwt),
                classId,
                userAgent));
    }

    @Operation(
            summary = "미리보기 학생 처음부터 다시",
            description = "새 미리보기 학생으로 바꾸고(옛 미리보기 학생은 비활성·로그아웃, 기록은 남음) 그 학생으로 들어간다." + COMMON)
    @PostMapping("/api/v1/teacher/classes/{classId}/preview/reset")
    public ResponseEntity<PreviewEnterResponse> reset(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent) {
        return respond(previews.resetAndEnter(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                Principals.sessionIdOrNull(jwt),
                classId,
                userAgent));
    }

    private static ResponseEntity<PreviewEnterResponse> respond(PreviewEntry entry) {
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        entry.cookies().forEach(cookie -> response.header(HttpHeaders.SET_COOKIE, cookie.toString()));
        return response.body(new PreviewEnterResponse(
                new PreviewEnterResponse.UserInfo(entry.studentId(), entry.studentName(), "student"),
                new PreviewEnterResponse.ClassRef(entry.classId(), entry.className())));
    }
}
