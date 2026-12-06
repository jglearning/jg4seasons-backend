package com.jglearning.jg4seasons.auth.api;

import org.jspecify.annotations.Nullable;

/**
 * 등록할 학생. 개인정보는 이름·학교·학년만. 정리(앞뒤 공백 제거, 빈 학교·학년 = null)는 StudentAccounts가 한다.
 *
 * <p>personalCode: 지정한 개인 코드(ADR 0050), null이면 서버가 무작위 발급. 형식(숫자 4자리)은 여기서 확인한다 — 빈 문자열을 null로 바꾸는 일은 요청을
 * 받는 쪽 몫.
 */
public record NewStudent(
        String name,
        @Nullable String school,
        @Nullable String grade,
        @Nullable String personalCode) {

    public NewStudent {
        if (personalCode != null) {
            PersonalCodes.requireFormat(personalCode);
        }
    }

    /** 무작위 발급 */
    public NewStudent(String name, @Nullable String school, @Nullable String grade) {
        this(name, school, grade, null);
    }

    /** 평문 코드를 로그에 남기지 않게 */
    @Override
    public String toString() {
        return "NewStudent[name=" + name + ", chosenCode=" + (personalCode != null) + "]";
    }
}
