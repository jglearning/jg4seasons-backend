package com.jglearning.archfixture.auth;

/** 정상 예제: 백필용 조건부 UPDATE를 부를 수 있는 유일한 곳 */
public class PersonalCodeBackfill {

    int run(AuthIdentityRepository identities) {
        return identities.fillCodeCipher(1L, "hash", new byte[0], 2)
                + identities.rewrapCodeCipher(1L, "hash", new byte[0], new byte[0], 2);
    }

    /** 다른 리포지토리 메서드는 누구나 부른다 */
    AuthIdentity read(AuthIdentityRepository identities) {
        return identities.findById(1L);
    }
}
