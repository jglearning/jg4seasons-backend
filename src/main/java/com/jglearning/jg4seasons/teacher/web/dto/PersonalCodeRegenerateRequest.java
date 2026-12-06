package com.jglearning.jg4seasons.teacher.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;

/** 4.8 개인 코드 재발급 본문(선택, ADR 0050). 본문이 없거나 personalCode가 없거나 빈 문자열이면 무작위. */
public record PersonalCodeRegenerateRequest(
        @Schema(
                description = "지정할 새 개인 코드: 숫자 4자리 문자열, 0으로 시작 가능. 없거나 빈 문자열이면 서버가 무작위로 발급."
                        + " 학원에서 이미 쓰는 번호(그 학생의 지금 번호 포함)는 409 PERSONAL_CODE_TAKEN",
                example = "0423")
        @Pattern(regexp = "^([0-9]{4})?$", message = "개인 코드는 숫자 4자리예요")
        @Nullable
        String personalCode) {

    /** 지정한 번호, 지정 안 함이면 null */
    public @Nullable String chosen() {
        return personalCode == null || personalCode.isEmpty() ? null : personalCode;
    }
}
