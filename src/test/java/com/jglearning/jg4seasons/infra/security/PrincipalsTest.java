package com.jglearning.jg4seasons.infra.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** access JWT에서 세션 id(sid, ADR 0048) 꺼내기. */
class PrincipalsTest {

    private static Jwt jwt(Object sid) {
        Jwt.Builder builder = Jwt.withTokenValue("t")
                .header("alg", "HS256")
                .subject("7")
                .issuedAt(Instant.EPOCH)
                .expiresAt(Instant.EPOCH.plusSeconds(60));
        if (sid != null) {
            builder.claim("sid", sid);
        }
        return builder.build();
    }

    @Test
    void sid가_있으면_그_값() {
        assertThat(Principals.sessionIdOrNull(jwt(42L))).isEqualTo(42L);
    }

    @Test
    void sid가_없으면_null() {
        assertThat(Principals.sessionIdOrNull(jwt(null))).isNull();
    }

    @Test
    void sid가_숫자가_아니면_null() {
        assertThat(Principals.sessionIdOrNull(jwt("42"))).isNull();
    }
}
