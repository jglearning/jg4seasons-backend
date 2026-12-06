package com.jglearning.jg4seasons.admin.web.dto;

import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 5.2 학생 등록. 한 명도 배열로. 학생 개인정보는 이름·학교·학년만. */
public record StudentCreateRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "1~50명")
        @NotNull
        @Size(min = 1, max = 50, message = "학생은 1~50명이에요")
        List<@NotNull @Valid StudentCreateItem> students) {

    public record StudentCreateItem(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "1~30자")
            @NotBlank
            @Size(min = 1, max = 30)
            String name,

            @Schema(description = "50자 이하") @Size(max = 50) String school,

            @Schema(description = "10자 이하(예: 중1)") @Size(max = 10)
            String grade,

            @Schema(
                    description = "지정할 개인 코드(ADR 0050): 숫자 4자리 문자열, 0으로 시작 가능. 없거나 빈 문자열이면 서버가 무작위로 발급."
                            + " 같은 요청 안 중복은 400, 학원에서 이미 쓰면 409 PERSONAL_CODE_TAKEN",
                    example = "0423")
            @Pattern(regexp = PersonalCodes.OPTIONAL_REGEXP, message = PersonalCodes.MESSAGE)
            String personalCode) {

        /** 빈 문자열 = 지정 안 함(학교·학년의 "빈 값 = 없음"과 같은 규칙, ADR 0050). @Pattern은 null을 통과시켜 검사 결과는 같다 */
        public StudentCreateItem {
            personalCode = personalCode == null || personalCode.isEmpty() ? null : personalCode;
        }

        /** 평문 번호를 남기지 않는다(ADR-22) */
        @Override
        public String toString() {
            return "StudentCreateItem[name=" + name + ", chosenCode=" + (personalCode != null) + "]";
        }
    }
}
