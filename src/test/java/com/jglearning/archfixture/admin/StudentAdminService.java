package com.jglearning.archfixture.admin;

/** 관리 범위 규칙 정상 예제: 공개 메서드마다 계산하고 확인. 비공개 도우미는 규칙 밖. */
public class StudentAdminService {
    private final ManageScopes scopes;

    public StudentAdminService(ManageScopes scopes) {
        this.scopes = scopes;
    }

    public void update(long academyId, long actorId, long studentId) {
        ManageScope scope = scopes.of(academyId, actorId);
        scope.requireStudent(studentId);
        helper();
    }

    private void helper() {}
}
