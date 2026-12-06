package com.jglearning.jg4seasons.teacher.web.dto;

import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;

/** 4.8 개인 코드 재발급 본문(선택, ADR 0050). 본문이 없거나 personalCode가 없거나 빈 문자열이면 무작위. */
public record PersonalCodeRegenerateRequest(
        @Schema(
                description = "지정할 새 개인 코드: 숫자 4자리 문자열, 0으로 시작 가능. 없거나 빈 문자열이면 서버가 무작위로 발급."
                        + " 학원에서 이미 쓰는 번호(그 학생의 지금 번호 포함)는 409 PERSONAL_CODE_TAKEN",
                example = "0423")
        @Pattern(regexp = PersonalCodes.OPTIONAL_REGEXP, message = PersonalCodes.MESSAGE)
        @Nullable
        String personalCode) {

    /** 빈 문자열 = 지정 안 함. 접근자가 늘 정리된 값(null 또는 4자리)을 준다. @Pattern은 null을 통과시켜 검사 결과는 같다 */
    public PersonalCodeRegenerateRequest {
        personalCode = personalCode == null || personalCode.isEmpty() ? null : personalCode;
    }

    /** 평문 번호를 남기지 않는다(ADR-22) */
    @Override
    public String toString() {
        return "PersonalCodeRegenerateRequest[chosenCode=" + (personalCode != null) + "]";
    }
}
