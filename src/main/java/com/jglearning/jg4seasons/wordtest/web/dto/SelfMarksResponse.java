package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 저장한 뒤 그 제출의 점수 */
public record SelfMarksResponse(
        @Schema(description = "맞은 문항 수 = total − 틀린 번호 수", requiredMode = Schema.RequiredMode.REQUIRED)
        int score,

        @Schema(description = "그 제출의 문항 수", requiredMode = Schema.RequiredMode.REQUIRED)
        int total) {}
