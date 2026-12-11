package com.jglearning.jg4seasons.academy.api;

import java.util.Set;

/**
 * 단어시험을 쓸 수 있는 반(ADR 0052, 학부모 동의를 받은 반만). 학원 전체({@link All})와 목록({@link Only})을 타입으로 나눈다 — 빈 목록은 "아무 반도 아님"이라
 * "설정 없음"(전체)과 정반대 뜻이다. 허용 판단은 {@link #allows}로 하고, 갈래를 나눌 때는 {@code default} 없는 {@code switch}로(갈래가 늘면 컴파일 오류).
 * {@link Only#classIds()}는 목록 자체가 필요할 때(허용 반 표시 등)만 쓴다(#133)
 */
public sealed interface WordTestClassScope permits WordTestClassScope.All, WordTestClassScope.Only {

    /** 이 반 학생이 단어시험을 쓸 수 있는가 */
    boolean allows(long classId);

    /** settings에 허용 반 설정이 없음: 학원 전체 */
    record All() implements WordTestClassScope {
        @Override
        public boolean allows(long classId) {
            return true;
        }
    }

    /** settings에 적힌 반만. 빈 목록이면 어느 반도 허용하지 않는다 */
    record Only(Set<Long> classIds) implements WordTestClassScope {
        public Only {
            classIds = Set.copyOf(classIds);
        }

        @Override
        public boolean allows(long classId) {
            return classIds.contains(classId);
        }
    }
}
