package com.jglearning.archfixture.admin;

/** 예제용 범위 만들기(운영 admin.ManageScopes.of와 같은 이름). 범위 값을 만들어도 되는 유일한 곳 */
public class ManageScopes {
    public ManageScope of(long academyId, long actorId) {
        return new ManageScope.WholeAcademy(academyId);
    }
}
