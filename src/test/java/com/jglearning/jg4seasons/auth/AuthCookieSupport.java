package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.token.JwtIssuer;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;

/** 테스트에서 학생 쿠키(access JWT + csrf)를 만든다. 실제 발급기(JwtIssuer)를 쓴다. */
@Component
public class AuthCookieSupport {

    public static final String CSRF_HEADER = "X-CSRF";
    public static final String CSRF_VALUE = "test-csrf-value";

    private final JwtIssuer issuer;

    public AuthCookieSupport(JwtIssuer issuer) {
        this.issuer = issuer;
    }

    public Cookie access(long userId, UserRole role, Long academyId) {
        return new Cookie("access", issuer.issueAccess(userId, role, academyId, null)); // sid 없음 = 배포 직후 옛 access 모양
    }

    public Cookie studentAccess(long userId, long academyId) {
        return access(userId, UserRole.STUDENT, academyId);
    }

    /** 운영자 access — aca 없음(ADR 0032) */
    public Cookie operatorAccess(long userId) {
        return access(userId, UserRole.SUPERADMIN, null);
    }

    /** 쿠키 refresh 값이 가리키는 refresh_token 행 id(DB에는 SHA-256 hex만 있다) */
    public static long refreshRowId(JdbcTemplate jdbc, String refreshValue) {
        try {
            String hash = HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256").digest(refreshValue.getBytes(StandardCharsets.UTF_8)));
            return jdbc.queryForObject("select id from refresh_token where token_hash = ?", Long.class, hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** access JWT의 sid(ADR 0048) */
    public static long sidOf(JwtDecoder decoder, String access) {
        return ((Number) decoder.decode(access).getClaim("sid")).longValue();
    }

    public static Cookie csrf() {
        return new Cookie("csrf", CSRF_VALUE);
    }
}
