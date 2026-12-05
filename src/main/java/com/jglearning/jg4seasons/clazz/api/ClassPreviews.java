package com.jglearning.jg4seasons.clazz.api;

import java.util.Optional;

/**
 * 반 미리보기 소속(ADR 0047). 교사·관리자(owner) × 반마다 미리보기 학생 하나. 범위 확인(담당 반·관리자)은 호출자(teacher)가 먼저 끝낸다. 같은 트랜잭션에서
 * lockClass를 먼저 부른 뒤 나머지를 부른다(같은 반의 만들기·바꾸기를 줄 세움).
 */
public interface ClassPreviews {

    /** 반 행 잠금. 그 학원에 없는 반은 404 NOT_FOUND */
    void lockClass(long academyId, long classId);

    /** 그 교사·관리자의 그 반 미리보기 학생. 잠금 읽기 */
    Optional<Long> studentOf(long academyId, long classId, long ownerId);

    /** 새 소속 행. 이미 있으면 UNIQUE 위반(호출자가 studentOf로 먼저 확인) */
    void attach(long academyId, long classId, long ownerId, long studentId);

    /** 소속 행의 학생을 바꾸고 옛 학생 id를 돌려준다. 행이 없으면 IllegalStateException */
    long replace(long academyId, long classId, long ownerId, long newStudentId);
}
