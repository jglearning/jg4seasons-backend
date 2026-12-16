package com.jglearning.jg4seasons.academy.api;

/**
 * 단어시험 채점 방식(ADR 0052·0055). 학원 settings {@code wordTest.grading}의 값이자 제출 행 {@code grading_mode}의 값 — 제출 때 학원 값을 행에 복사하고, 이후
 * 판단은 행 값으로 한다. 분기는 default 없는 switch 식으로(값을 더하면 처리하지 않은 곳이 컴파일 오류)
 */
public enum WordTestGrading {
    /** 학생이 정답을 보고 틀린 번호를 표시(0단계). AI 채점 작업을 만들지 않는다 */
    SELF("self"),
    /** AI가 답안지를 읽어 채점 */
    AI("ai"),
    /** 사진을 올리면 정답만 보여 준다. 표시·점수·채점 작업 없음(ADR 0055) */
    VIEW("view");

    private final String value;

    WordTestGrading(String value) {
        this.value = value;
    }

    /** settings·DB에 쓰는 소문자 값 */
    public String value() {
        return value;
    }

    /** 소문자 값만 받는다. 모르는 값은 IllegalArgumentException */
    public static WordTestGrading fromValue(String value) {
        for (WordTestGrading grading : values()) {
            if (grading.value.equals(value)) {
                return grading;
            }
        }
        throw new IllegalArgumentException("모르는 채점 방식: " + value);
    }
}
