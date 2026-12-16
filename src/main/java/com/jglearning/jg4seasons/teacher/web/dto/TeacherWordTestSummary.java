package com.jglearning.jg4seasons.teacher.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 목록의 제출 요약(문항 없음). 상세는 D-6 */
public record TeacherWordTestSummary(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제출 id(D-6 경로)")
        long id,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "pending·grading이면 채점 중, graded·failed에서 멈춤. confirming은 스스로 채점 제출의 학생 표시 대기(표시하면 graded)."
                                + " submitted는 정답만 보기 제출(채점 없이 끝남, 점수 없음). rejected는 2단계(지금은 오지 않음)",
                allowableValues = {"pending", "grading", "confirming", "graded", "rejected", "failed", "submitted"})
        String status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "채점 방식. self 스스로 채점(confirming = 학생 표시 대기), ai 사진 채점(지금 ai는 pending·grading·graded·failed만),"
                                + " view 정답만 보기(늘 submitted). 제출 때 정해진 값으로 학원 설정이 바뀌어도 그대로",
                allowableValues = {"self", "ai", "view"})
        String gradingMode,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "맞은(correct) 문항 수. graded가 아니면 null")
        Integer score,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 회차·영역의 문항 수(unclear 포함)")
        int total,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 학생·회차·영역의 몇 번째 제출(1부터)")
        int attemptNo,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제출 시각(UTC)")
        Instant submittedAt) {}
