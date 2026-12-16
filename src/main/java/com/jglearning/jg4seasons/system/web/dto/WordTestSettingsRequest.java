package com.jglearning.jg4seasons.system.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 운영자 학원 단어시험 설정 바꾸기(#142). 세 칸 모두 보낸다(빠진 칸 = 400). 학원 전체(classIds null)로는 바꿀 수 없다 */
public record WordTestSettingsRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "학원 단어시험 켜기(features.wordTest)") @NotNull
        Boolean enabled,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"self", "ai", "view"},
                description =
                        "채점 방식. self 스스로 채점, ai 사진 채점, view 정답만 보기(점수 없음)." + " 바꾸면 새 제출부터 적용되고 이미 낸 제출은 그때 방식 그대로")
        @NotNull
        @Pattern(regexp = "^(self|ai|view)$", message = "채점 방식은 self·ai·view 중 하나예요")
        String grading,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "단어시험을 쓸 반 id, 0~200개. null 불가(학원 전체로 바꾸는 길 없음). enabled true면 1개 이상. 같은 id는 한 번으로."
                        + " 그 학원 반이 아닌 id가 있으면 404, 지금 목록에 없던 반을 새로 넣을 때 진행 중이 아니면 400 — 둘 다 아무것도 바뀌지 않는다")
        @NotNull
        @Size(max = MAX_CLASSES, message = "반은 {max}개까지 고를 수 있어요")
        List<@NotNull @Positive Long> classIds) {

    /** 바꾸면 classIds의 @Schema 설명(0~200개)도 함께 */
    public static final int MAX_CLASSES = 200;
}
