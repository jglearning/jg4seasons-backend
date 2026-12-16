package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** 5.2 퇴원생 목록 한 쪽(ADR 0057) */
public record WithdrawnStudentsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 학원 퇴원생 전체 수")
        long total,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<WithdrawnStudentItem> items) {

    @Schema(name = "WithdrawnStudentItem")
    public record WithdrawnStudentItem(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            String school,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            String grade,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    nullable = true,
                    description = "퇴원 시각(초 단위). 감사 기록 없던 옛 퇴원생은 null")
            Instant withdrawnAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    nullable = true,
                    description = "퇴원시킨 사람(지금 이름). 모르거나 계정이 지워졌으면 null")
            WithdrawnStudentActor withdrawnBy) {}

    @Schema(name = "WithdrawnStudentActor")
    public record WithdrawnStudentActor(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {}
}
