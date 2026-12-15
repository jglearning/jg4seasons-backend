package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 개인 코드 AES-256-GCM(ADR 0054). 로그인 확인은 여전히 HMAC({@link PersonalCodeHasher}) — 이 값은 반 카드 다시 보기에만 쓴다.
 *
 * <ul>
 *   <li>nonce: 쓸 때마다 SecureRandom 12바이트, 암호문 앞에 붙여 한 칸에. 같은 키로 nonce를 다시 쓰면 GCM은 평문 XOR과 인증 키가 드러난다
 *   <li>AAD: {@code personal_code:<userId>}. 학생당 개인 코드 행은 하나(UNIQUE(user_id, provider))라 다른 학생 행에 옮겨 붙이면 태그 검증에서
 *       실패한다
 *   <li>키: 쓰기는 활성 버전, 읽기는 행의 버전. 키는 pepper와 다른 값이어야 한다(같으면 비밀값을 둘로 나눈 의미가 없다)
 * </ul>
 *
 * 예외 메시지에는 평문·키·암호문을 넣지 않는다.
 */
@Component
class PersonalCodeCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    static final int NONCE_BYTES = 12;
    static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;

    private final Map<Integer, SecretKey> keys;
    private final int activeVersion;
    private final SecureRandom random = new SecureRandom();

    PersonalCodeCipher(PersonalCodeKeyProperties properties, AuthProperties auth) {
        byte[] pepper = auth.personalCodePepper().getBytes(StandardCharsets.UTF_8);
        Map<Integer, SecretKey> loaded = new TreeMap<>();
        properties.decodedKeys().forEach((version, key) -> {
            if (MessageDigest.isEqual(key, pepper)
                    || properties.personalCodeKeys().get(version).strip().equals(auth.personalCodePepper())) {
                throw new IllegalArgumentException(
                        "jg4seasons.auth.personal-code-keys[" + version + "]가 personal-code-pepper와 같다");
            }
            loaded.put(version, new SecretKeySpec(key, "AES"));
            Arrays.fill(key, (byte) 0);
        });
        this.keys = Map.copyOf(loaded);
        this.activeVersion = properties.personalCodeKeyActive();
    }

    /** 활성 버전 키로 암호화한다. 형식이 틀린 코드는 IllegalArgumentException(호출자 버그, 메시지에 값 없음) */
    SealedCode seal(long userId, String personalCode) {
        PersonalCodes.requireFormat(personalCode);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION); // Cipher는 스레드 안전하지 않아 호출마다 만든다
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeVersion), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(userId));
            byte[] sealed = cipher.doFinal(personalCode.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[NONCE_BYTES + sealed.length];
            System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
            System.arraycopy(sealed, 0, out, NONCE_BYTES, sealed.length);
            return new SealedCode(out, activeVersion);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM으로 개인 코드를 암호화할 수 없다", e);
        }
    }

    /** 행의 키 버전으로 푼다. 풀 수 없으면 PersonalCodeUnreadableException(이유 포함) */
    String open(long userId, SealedCode sealed) {
        SecretKey key = keys.get(sealed.keyVersion());
        if (key == null) {
            throw new PersonalCodeUnreadableException(
                    PersonalCodeUnreadableException.Reason.UNKNOWN_KEY_VERSION,
                    "개인 코드 키 버전 " + sealed.keyVersion() + "이 설정에 없다",
                    null);
        }
        byte[] bytes = sealed.bytes();
        if (bytes.length < NONCE_BYTES + TAG_BYTES) {
            throw new PersonalCodeUnreadableException(
                    PersonalCodeUnreadableException.Reason.TAMPERED, "개인 코드 암호문 길이가 틀리다", null);
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES));
            cipher.updateAAD(aad(userId));
            return new String(cipher.doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            throw new PersonalCodeUnreadableException(
                    PersonalCodeUnreadableException.Reason.TAMPERED, "개인 코드 암호문 태그 검증에 실패했다", e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM으로 개인 코드를 풀 수 없다", e);
        }
    }

    int activeVersion() {
        return activeVersion;
    }

    private static byte[] aad(long userId) {
        return ("personal_code:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
