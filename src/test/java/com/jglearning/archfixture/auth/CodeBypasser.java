package com.jglearning.archfixture.auth;

/** 위반 예제: Store를 거치지 않고 엔티티를 직접 바꾼다(해시와 암호문이 어긋날 수 있다) */
public class CodeBypasser {

    void reissue(AuthIdentity identity) {
        identity.reissuePersonalCode("hash", new byte[0]);
    }

    AuthIdentity create() {
        return AuthIdentity.personalCode("hash", new byte[0]);
    }

    /** 다른 메서드는 불러도 된다 */
    String read(AuthIdentity identity) {
        return identity.identifier();
    }
}
