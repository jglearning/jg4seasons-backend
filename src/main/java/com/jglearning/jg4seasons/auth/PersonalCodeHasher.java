package com.jglearning.jg4seasons.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 개인 코드 저장값 = HMAC-SHA256(pepper, academyId + ":" + code), 소문자 hex 64자(ADR-22).
 *
 * <p>값에 학원 id가 들어가 개인 코드는 학원 안에서 고유하고, auth_identity UNIQUE(provider, identifier)로 한 번에 찾는다. 평문은 받기만 하고
 * 어디에도 남기지 않는다.
 */
@Component
public class PersonalCodeHasher {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public PersonalCodeHasher(AuthProperties properties) {
        this.key = new SecretKeySpec(properties.personalCodePepper().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    public String hash(long academyId, String personalCode) {
        Mac mac = newMac(); // Mac은 스레드 안전하지 않아 호출마다 만든다
        return digest(mac, academyId, personalCode);
    }

    /**
     * 그 학원의 0000~9999 해시 → 코드 표(ADR 0054 백필 역산 전용). HMAC 입력이 {@code academyId:code}라 학원마다 표 하나, Mac 하나로 1만 번. 4자리
     * 코드라서만 되는 일 — 로그인·조회는 쓰지 않는다
     */
    Map<String, String> table(long academyId) {
        Mac mac = newMac();
        Map<String, String> table = new HashMap<>(PersonalCodeGenerator.BOUND * 2);
        for (int i = 0; i < PersonalCodeGenerator.BOUND; i++) {
            String code = String.format("%04d", i);
            table.put(digest(mac, academyId, code), code);
        }
        return table;
    }

    private Mac newMac() {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256을 쓸 수 없다", e);
        }
    }

    /** doFinal은 Mac을 처음 상태로 돌려놓아 같은 Mac으로 이어서 쓸 수 있다 */
    private static String digest(Mac mac, long academyId, String personalCode) {
        return HexFormat.of().formatHex(mac.doFinal((academyId + ":" + personalCode).getBytes(StandardCharsets.UTF_8)));
    }
}
