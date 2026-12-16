package com.jglearning.archfixture.admin;

/** 위반 예제: ManageScopes를 거치지 않고 학원 전체 범위를 직접 만든다. */
public class ScopeForger {
    public ManageScope forge(long academyId) {
        return new ManageScope.WholeAcademy(academyId);
    }
}
