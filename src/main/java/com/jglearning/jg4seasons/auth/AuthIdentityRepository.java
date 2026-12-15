package com.jglearning.jg4seasons.auth;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 학원 범위 엔티티가 아니다(AuthIdentity 주석). 찾은 user_id는 UserRepository로 학원 범위에서 다시 읽는다. */
public interface AuthIdentityRepository extends Repository<AuthIdentity, Long> {

    Optional<AuthIdentity> findByProviderAndIdentifier(AuthProvider provider, String identifier);

    boolean existsByUserIdAndProvider(Long userId, AuthProvider provider);

    Optional<AuthIdentity> findByUserIdAndProvider(Long userId, AuthProvider provider);

    boolean existsByProviderAndIdentifier(AuthProvider provider, String identifier);

    /** 교사 로그인: 로그인 아이디로 비밀번호 수단을 행 잠금으로 읽는다(같은 계정 동시 실패가 5회를 넘지 못하게) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from AuthIdentity i where i.provider = com.jglearning.jg4seasons.auth.AuthProvider.PASSWORD"
            + " and i.identifier = :loginId")
    Optional<AuthIdentity> findPasswordIdentityForUpdate(@Param("loginId") String loginId);

    List<AuthIdentity> findByUserIdInAndProvider(Collection<Long> userIds, AuthProvider provider);

    /**
     * 백필 fill(ADR 0054): 읽은 뒤 identifier가 그대로일 때만 암호문을 채운다 — 그 사이 앱이 재발급한 행(새 해시·새 암호문)을 옛 코드로 덮지 않는다. 바뀐 행 수(0
     * 또는 1). 해시는 바꾸지 않는다. PersonalCodeBackfill만 부른다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AuthIdentity i set i.codeCipher = :cipher, i.codeKeyVersion = :version"
            + " where i.id = :id and i.identifier = :identifier")
    int fillCodeCipher(
            @Param("id") Long id,
            @Param("identifier") String identifier,
            @Param("cipher") byte[] cipher,
            @Param("version") Integer version);

    /**
     * 백필 rewrap(ADR 0054): identifier와 옛 암호문이 둘 다 그대로일 때만 활성 키 암호문으로 바꾼다. 바뀐 행 수(0 또는 1). PersonalCodeBackfill만 부른다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AuthIdentity i set i.codeCipher = :cipher, i.codeKeyVersion = :version"
            + " where i.id = :id and i.identifier = :identifier and i.codeCipher = :oldCipher")
    int rewrapCodeCipher(
            @Param("id") Long id,
            @Param("identifier") String identifier,
            @Param("oldCipher") byte[] oldCipher,
            @Param("cipher") byte[] cipher,
            @Param("version") Integer version);

    AuthIdentity save(AuthIdentity identity);

    AuthIdentity saveAndFlush(AuthIdentity identity);
}
