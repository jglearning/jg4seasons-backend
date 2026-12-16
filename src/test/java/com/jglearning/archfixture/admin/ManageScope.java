package com.jglearning.archfixture.admin;

/** 예제용 관리 범위(운영 admin.ManageScope와 같은 이름의 확인 메서드·값). */
public interface ManageScope {
    void requireClass(long classId);

    void requireStudent(long studentId);

    /** 예제용 학원 전체 범위 — ManageScopes만 만든다 */
    record WholeAcademy(long academyId) implements ManageScope {
        @Override
        public void requireClass(long classId) {}

        @Override
        public void requireStudent(long studentId) {}
    }
}
