package com.jglearning.jg4seasons.auth.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 1.7 내 정보. refresh(1.5) 성공 응답도 같은 형태다. */
public record MeResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"student", "teacher", "admin", "superadmin"})
        String role,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "운영자(superadmin)는 null — 학원에 속하지 않는다")
        AcademyRef academy,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "미리보기 학생(교사가 반 화면에서 학생 화면으로 들어온 세션)이면 true. role은 student 그대로. "
                        + "refresh가 실패하면 개인 코드 입력이 아니라 교사 로그인으로 보낸다")
        boolean preview) {

    public record AcademyRef(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {}
}
