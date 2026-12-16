package com.jglearning.jg4seasons.auth.api;

import java.time.Instant;
import java.util.Optional;

/**
 * 퇴원생 한 명(ADR 0057). withdrawnAt·withdrawnBy가 비면 퇴원 시각·퇴원시킨 사람을 모른다(감사 기록 없던 옛 퇴원생, 또는 퇴원시킨 사람 계정이 지워짐)
 */
public record WithdrawnStudent(
        long id,
        String name,
        Optional<String> school,
        Optional<String> grade,
        Optional<Instant> withdrawnAt,
        Optional<Actor> withdrawnBy) {

    /** 퇴원시킨 사람(지금 이름) */
    public record Actor(long id, String name) {}
}
