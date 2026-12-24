package com.jglearning.jg4seasons.system.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 운영자 학원 단어시험 설정(#142, ADR 0052). GET·PUT 응답 같은 모양 */
public record WordTestSettingsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "학원 단어시험 켜기(features.wordTest)")
        boolean enabled,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"self", "ai", "view"},
                description = "채점 방식 self·ai·view(정답만 보기). 설정이 없으면 self")
        String grading,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "단어시험을 쓸 반 id, 오름차순. null = 학원 전체(예전 설정 — 이 API로는 만들 수 없다). 빈 배열 = 아무 반도 아님")
        @Nullable
        List<Long> classIds,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "고를 수 있는 반: 진행 중 반 전부 + classIds에 있는 반(끝난 반 포함), 학원 반 목록과 같은 정한 순서. 보관 반은 classIds에 없으면 빠진다")
        List<WordTestSettingsClass> classes) {

    public WordTestSettingsResponse {
        classIds = classIds == null ? null : List.copyOf(classIds);
        classes = List.copyOf(classes);
    }

    @Schema(name = "WordTestSettingsClass")
    public record WordTestSettingsClass(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"active", "finished", "archived"},
                    description = "반 상태. 진행 중(active)이 아닌 반은 새로 고를 수 없다")
            String status,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "지금 소속 학생 수")
            int studentCount) {}
}
