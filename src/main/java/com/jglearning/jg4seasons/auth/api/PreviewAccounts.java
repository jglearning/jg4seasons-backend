package com.jglearning.jg4seasons.auth.api;

/**
 * 미리보기 학생 계정(ADR 0047). 반 소속(clazz.api.ClassPreviews)과 범위 확인(teacher)은 호출자가 한다. 미리보기 학생은 학생 계정 목록(StudentAccounts)에
 * 나오지 않는다.
 */
public interface PreviewAccounts {

    /** 미리보기 학생 이름(모든 미리보기 학생이 같다) */
    String STUDENT_NAME = "미리보기 학생";

    /** 활성 미리보기 학생(role preview_student, 이름 "미리보기 학생", 개인 코드 없음)을 만들고 id를 돌려준다 */
    long create(long academyId);

    /** 비활성으로 바꾸고 refresh를 모두 끊는다. 그 학원의 미리보기 학생이 아니면 IllegalStateException */
    void retire(long academyId, long studentId);
}
