package com.jglearning.jg4seasons.wordtest.web.dto;

import com.jglearning.jg4seasons.wordtest.grading.Section;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 스스로 채점 제출의 정답(ADR 0052). 제출 때 있던 문항만, 번호 순 */
public record AnswerKeyResponse(
        @Schema(description = "제출 id", requiredMode = Schema.RequiredMode.REQUIRED)
        long submissionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Section section,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Item> items) {

    public record Item(
            @Schema(description = "문항 번호", requiredMode = Schema.RequiredMode.REQUIRED)
            int no,

            @Schema(
                    description = "시험지의 문제(B는 우리말 뜻, A는 영어 단어, C는 보기 목록 — 화면은 C의 prompt를 보이지 않음)",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String prompt,

            @Schema(description = "정답", requiredMode = Schema.RequiredMode.REQUIRED)
            String answer,

            @Schema(description = "정답 대신 맞는 답(없으면 빈 배열). A 뜻은 참고용", requiredMode = Schema.RequiredMode.REQUIRED)
            List<String> accepted,

            @Schema(
                    description = "영역마다 뜻이 다르다: A 품사(명), B 인쇄된 첫 글자(g, a... o...), C 없음, D 첫 글자와 뜻·품사. 없으면 null",
                    nullable = true,
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String hint) {}
}
