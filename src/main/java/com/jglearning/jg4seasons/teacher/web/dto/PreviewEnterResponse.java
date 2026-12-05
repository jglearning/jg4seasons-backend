package com.jglearning.jg4seasons.teacher.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/** 4.9·4.10 응답: 학생 로그인(1.2)과 같은 모양. 토큰은 Set-Cookie로만. */
public record PreviewEnterResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UserInfo user,

        @JsonProperty("class") @Schema(name = "class", requiredMode = Schema.RequiredMode.REQUIRED)
        ClassRef clazz) {

    @Schema(name = "PreviewEnterUser")
    public record UserInfo(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "미리보기 학생 id")
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"student"})
            String role) {}

    @Schema(name = "PreviewEnterClass")
    public record ClassRef(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {}
}
