package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** 반 카드 다시 보기의 학생 한 명(ADR 0054). 평문은 이 응답과 발급·재발급 응답에서만. */
public record PersonalCodeCardItem(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "숫자 4자리(0으로 시작 가능). null = 다시 볼 수 없음(이 기능 전에 발급된 뒤 아직 옮기지 않았거나 저장값이 맞지 않음)"
                        + " — 카드에서 빼고 그 학생만 한 명 재발급",
                example = "0482")
        @Nullable
        String personalCode) {

    /** 로그에 개인 코드가 남지 않게 */
    @Override
    public String toString() {
        return "PersonalCodeCardItem[id=" + id + "]";
    }
}
