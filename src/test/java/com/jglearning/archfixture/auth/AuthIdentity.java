package com.jglearning.archfixture.auth;

/** 개인 코드 쓰기 규칙 예제: 앱의 AuthIdentity처럼 personalCode·reissuePersonalCode를 가진 엔티티 */
public class AuthIdentity {

    public static AuthIdentity personalCode(String hash, byte[] sealed) {
        return new AuthIdentity();
    }

    public void reissuePersonalCode(String hash, byte[] sealed) {}

    public String identifier() {
        return "";
    }
}
