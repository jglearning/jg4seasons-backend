package com.jglearning.jg4seasons.wordtest.grading;

import java.util.Locale;

/**
 * 판정이 애매한 이유. 1단계는 UNREADABLE·MEANING_UNMATCHED만 쓰고(판정은 unclear), READ_MISMATCH·NEAR_MISS는 2단계 학생 확인용. DB 값은 소문자 이름(V12·V22
 * CHECK)
 */
public enum UnsureReason {
    /** 두 번 읽은 값이 다름(2단계) */
    READ_MISMATCH,
    /** 정답과 한 글자 차이(2단계) */
    NEAR_MISS,
    /** 읽을 수 없음 */
    UNREADABLE,
    /** 뜻 쓰기(A)에서 허용 답과 다름(ADR 0053). 읽기 문제가 아니라 학생 글자 확인 대상이 아니고 교사가 판단한다. 읽은 글자를 저장한다 */
    MEANING_UNMATCHED;

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** 소문자 DB 값만 받는다. 모르는 값은 IllegalArgumentException */
    public static UnsureReason fromDb(String value) {
        for (UnsureReason v : values()) {
            if (v.dbValue().equals(value)) {
                return v;
            }
        }
        throw new IllegalArgumentException("모르는 애매한 이유: " + value);
    }
}
