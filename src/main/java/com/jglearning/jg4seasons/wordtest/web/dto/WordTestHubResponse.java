package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 회차의 단어시험 영역별 상태(허브) */
@Schema(name = "WordTestHub")
public record WordTestHubResponse(
        @Schema(description = "영역 A·B·C·D, 이 순서로 늘 네 개", requiredMode = Schema.RequiredMode.REQUIRED)
        List<Section> sections) {

    @Schema(name = "WordTestHubSection")
    public record Section(
            @Schema(
                    description = "A·B·C·D",
                    allowableValues = {"A", "B", "C", "D"},
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String section,

            @Schema(
                    description = "unavailable(문항 없음) · not_started(제출 없음) · awaiting_mark(스스로 채점, 표시 전)"
                            + " · grading(AI 채점 중) · done(채점 끝) · retake(다시 찍기) · submitted(정답만 보기 제출을 냄, 점수 없음)."
                            + " 그 영역의 가장 최근 제출 하나로 정한다",
                    allowableValues = {
                        "unavailable",
                        "not_started",
                        "awaiting_mark",
                        "grading",
                        "done",
                        "retake",
                        "submitted"
                    },
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String state,

            @Schema(
                    description = "가장 최근 제출의 채점 방식 self·ai·view(정답만 보기). 제출이 없거나 unavailable이면 null",
                    allowableValues = {"self", "ai", "view"},
                    nullable = true,
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String gradingMode,

            @Schema(
                    description = "가장 최근 제출 id. 제출이 없거나 unavailable이면 null",
                    nullable = true,
                    requiredMode = Schema.RequiredMode.REQUIRED)
            Long submissionId,

            @Schema(
                    description = "맞은 문항 수. done일 때만, 그 밖은 null",
                    nullable = true,
                    requiredMode = Schema.RequiredMode.REQUIRED)
            Integer score,

            @Schema(
                    description = "그 제출의 문항 수. done일 때만, 그 밖은 null",
                    nullable = true,
                    requiredMode = Schema.RequiredMode.REQUIRED)
            Integer total) {}
}
