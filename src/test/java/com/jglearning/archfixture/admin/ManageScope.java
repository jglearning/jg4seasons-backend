package com.jglearning.archfixture.admin;

/** 예제용 관리 범위(운영 admin.ManageScope와 같은 이름의 확인 메서드). */
public interface ManageScope {
    void requireClass(long classId);

    void requireStudent(long studentId);
}
