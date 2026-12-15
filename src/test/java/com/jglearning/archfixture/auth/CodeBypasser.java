package com.jglearning.archfixture.auth;

import java.util.function.BiFunction;

/** 위반 예제: Store·Backfill을 거치지 않고 개인 코드 칸을 직접 바꾼다(해시와 암호문이 어긋날 수 있다) */
public class CodeBypasser {

    void reissue(AuthIdentity identity) {
        identity.reissuePersonalCode("hash", new byte[0]);
    }

    AuthIdentity create() {
        return AuthIdentity.personalCode("hash", new byte[0]);
    }

    /** 메서드 참조도 쓰기다(호출만 보면 놓친다) */
    BiFunction<String, byte[], AuthIdentity> createLater() {
        return AuthIdentity::personalCode;
    }

    /** 백필용 조건부 UPDATE를 Backfill 밖에서 부른다 */
    int fill(AuthIdentityRepository identities) {
        return identities.fillCodeCipher(1L, "hash", new byte[0], 1);
    }

    /** 다른 메서드는 불러도 된다 */
    String read(AuthIdentity identity, AuthIdentityRepository identities) {
        identities.findById(1L);
        return identity.identifier();
    }
}
