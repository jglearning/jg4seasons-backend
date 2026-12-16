package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 담당 교사 고르기. 학원의 활성 교사·관리자, id 순. 아이디·역할은 없다(ADR 0056) */
public record TeacherOptionsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TeacherOption> items) {

    @Schema(name = "TeacherOption")
    public record TeacherOption(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {}
}
