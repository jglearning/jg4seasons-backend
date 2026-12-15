package com.jglearning.jg4seasons.auth.api;

import org.jspecify.annotations.Nullable;

/**
 * 반 카드 다시 보기의 학생 한 명(ADR 0054).
 *
 * @param personalCode 저장된 암호문을 풀어 로그인 해시와 맞춘 평문 4자리. 다시 볼 수 없으면 null(암호문 없음 — 백필 전, 풀리지 않음, 해시와 어긋남) —
 *     그 학생만 한 명 재발급
 */
public record PersonalCodeCard(
        long studentId, String name, @Nullable String personalCode) {

    /** 로그에 개인 코드가 남지 않게 */
    @Override
    public String toString() {
        return "PersonalCodeCard[studentId=" + studentId + "]";
    }
}
