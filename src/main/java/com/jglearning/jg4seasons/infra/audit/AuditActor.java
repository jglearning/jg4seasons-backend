package com.jglearning.jg4seasons.infra.audit;

import java.util.Set;

/**
 * 감사 기록의 행위자(ADR 0056). userId는 audit_log.actor_id, role은 detail의 role — 요청 때 DB의 지금 역할(admin·teacher). 반·담당 교사를 바꾸는
 * clazz api가 필수 인자로 받아, 새 호출 경로가 생겨도 기록이 빠지지 않게 한다
 */
public record AuditActor(long userId, String role) {

    private static final Set<String> ROLES = Set.of("admin", "teacher");

    public AuditActor {
        if (!ROLES.contains(role)) {
            throw new IllegalArgumentException("감사 행위자 역할은 admin·teacher: " + role);
        }
    }

    /** 관리자 전용 경로(requireActiveAdmin을 거친 요청)의 행위자 */
    public static AuditActor admin(long userId) {
        return new AuditActor(userId, "admin");
    }
}
