package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * 개인 코드 인증 수단에는 HMAC 값만 들어간다(평문 4자리를 넘기는 실수를 막는다 — ADR-22). 암호문은 해시와 함께만 들어간다(ADR 0054 — 해시만 있는 행을
 * 앱이 만들지 않는다).
 */
class AuthIdentityTest {

    static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    static final String DIGEST = "fc6c1936c93dc6d13b9a3cd1752a8d865c46223ecf17f1cb88fa3f7fa3b5f5a4";
    static final SealedCode SEALED = new SealedCode(new byte[32], 2);

    @Test
    void 평문_개인_코드는_거부하고_값을_드러내지_않는다() {
        assertThatThrownBy(() -> AuthIdentity.personalCode(1L, "3817", SEALED, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain("3817");
    }

    @Test
    void 대문자_hex나_길이가_다른_값도_거부한다() {
        assertThatThrownBy(() -> AuthIdentity.personalCode(1L, "A".repeat(64), SEALED, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuthIdentity.personalCode(1L, "a".repeat(63), SEALED, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void HMAC_저장값과_암호문을_함께_받는다() {
        AuthIdentity identity = AuthIdentity.personalCode(1L, DIGEST, SEALED, NOW);

        assertThat(identity.getProvider()).isEqualTo(AuthProvider.PERSONAL_CODE);
        assertThat(identity.sealedCode()).contains(SEALED);
    }

    @Test
    void 암호문_없이는_만들지_않는다() {
        assertThatThrownBy(() -> AuthIdentity.personalCode(1L, DIGEST, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 재발급은_해시와_암호문을_함께_바꾼다() {
        AuthIdentity identity = AuthIdentity.personalCode(1L, DIGEST, SEALED, NOW);
        SealedCode next = new SealedCode(new byte[40], 3);

        identity.reissuePersonalCode("a".repeat(64), next, NOW.plusSeconds(60));

        assertThat(identity.identifier()).isEqualTo("a".repeat(64));
        assertThat(identity.sealedCode()).contains(next);
        assertThat(identity.getIssuedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void 칸에_들어갈_수_없는_암호문은_쓰는_순간_거부한다() {
        // nonce 12 + 태그 16 = 28바이트 미만, VARBINARY(64) 초과, 키 버전 1~255 밖(TINYINT UNSIGNED·키 설정 범위)
        for (SealedCode bad : new SealedCode[] {
            new SealedCode(new byte[27], 2),
            new SealedCode(new byte[65], 2),
            new SealedCode(new byte[32], 0),
            new SealedCode(new byte[32], 256)
        }) {
            assertThatThrownBy(() -> AuthIdentity.personalCode(1L, DIGEST, bad, NOW))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        AuthIdentity identity = AuthIdentity.personalCode(1L, DIGEST, SEALED, NOW);
        assertThatThrownBy(() -> identity.reissuePersonalCode("a".repeat(64), new SealedCode(new byte[10], 2), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(identity.identifier()).isEqualTo(DIGEST);
    }

    @Test
    void 저장된_값은_검사하지_않고_읽는다() {
        // 읽기는 막지 않는다: 깨진 값은 판정이 TAMPERED로 그 학생만 null 처리(반 전체 500 방지)
        assertThat(new SealedCode(new byte[10], 0).keyVersion()).isZero();
    }

    @Test
    void 재발급에_암호문이_없으면_아무것도_바꾸지_않는다() {
        AuthIdentity identity = AuthIdentity.personalCode(1L, DIGEST, SEALED, NOW);

        assertThatThrownBy(() -> identity.reissuePersonalCode("a".repeat(64), null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(identity.identifier()).isEqualTo(DIGEST);
    }
}
