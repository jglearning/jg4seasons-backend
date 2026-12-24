package com.jglearning.jg4seasons.admin.web.dto;

import com.jglearning.jg4seasons.admin.web.dto.ClassResponse.ClassLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 반 고르기(이동 대상 등). 학원의 진행 중 반, 정한 순서(ADR 0061). 학생·가입 코드는 없다(ADR 0056) */
public record ClassOptionsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ClassOption> items) {

    @Schema(name = "ClassOption")
    public record ClassOption(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ClassLevel level,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"겨울", "봄", "여름", "가을", "새봄"})
            String season) {}
}
