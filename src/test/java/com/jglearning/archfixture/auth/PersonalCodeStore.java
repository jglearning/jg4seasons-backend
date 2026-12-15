package com.jglearning.archfixture.auth;

/** 정상 예제: 개인 코드 쓰기를 부를 수 있는 유일한 곳 */
public class PersonalCodeStore {

    void write(AuthIdentity existing) {
        if (existing == null) {
            AuthIdentity.personalCode("hash", new byte[0]);
        } else {
            existing.reissuePersonalCode("hash", new byte[0]);
        }
    }
}
