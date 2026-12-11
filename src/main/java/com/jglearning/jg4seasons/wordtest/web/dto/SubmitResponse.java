package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** D-2 제출 결과. 채점은 따로 돌고, 결과는 제출 조회(D-3)를 2초 간격으로 */
@Schema(name = "WordTestSubmitResponse")
public record SubmitResponse(
        @Schema(description = "제출 id", requiredMode = Schema.RequiredMode.REQUIRED)
        long id,

        @Schema(
                description = "제출 상태. 새 제출은 AI 채점이면 pending, 스스로 채점이면 confirming(정답을 보고 틀린 번호를 저장할 차례)",
                allowableValues = {"pending", "grading", "confirming", "graded", "rejected", "failed"},
                requiredMode = Schema.RequiredMode.REQUIRED)
        String status) {}
