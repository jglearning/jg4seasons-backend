package com.jglearning.archfixture.auth.api;

/** 예제용 교직원 확인(운영 auth.api.StaffAccounts의 관리자 확인과 같은 이름). */
public interface StaffAccounts {
    void requireActiveAdmin(long academyId, long actorId);
}
