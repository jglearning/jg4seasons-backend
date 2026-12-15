package com.jglearning.archfixture.auth;

/** 개인 코드 암호문 갱신 규칙 예제: 앱의 AuthIdentityRepository처럼 백필용 조건부 UPDATE를 가진 리포지토리 */
public interface AuthIdentityRepository {

    int fillCodeCipher(Long id, String identifier, byte[] cipher, Integer version);

    int rewrapCodeCipher(Long id, String identifier, byte[] oldCipher, byte[] cipher, Integer version);

    AuthIdentity findById(Long id);
}
