package com.jglearning.jg4seasons.auth;

import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 개인 코드 암호화 키(ADR 0054, jg4seasons.auth.personal-code-keys·personal-code-key-active). 키는 환경 변수로만 넣는다.
 *
 * <p>버전마다 base64 32바이트(AES-256). 쓰기는 활성 버전, 읽기는 행의 버전({@code code_key_version}, TINYINT UNSIGNED라 1~255). 키 교체는 새 버전을
 * 더하고 활성만 바꾼 뒤 rewrap — 옛 키는 rewrap·verify가 끝난 뒤에 지운다. 오류 메시지·toString에 키 값은 넣지 않는다. pepper와 같은 값인지는
 * {@link PersonalCodeCipher}가 본다(AuthProperties와 함께 봐야 해서).
 *
 * @param personalCodeKeys 버전 → base64 키. 운영 JG4SEASONS_PERSONAL_CODE_KEY_1(버전이 늘면 application.yaml에 자리 추가 후 배포)
 * @param personalCodeKeyActive 새로 쓸 때의 버전(기본 1). 운영 JG4SEASONS_PERSONAL_CODE_KEY_ACTIVE
 */
@ConfigurationProperties("jg4seasons.auth")
public record PersonalCodeKeyProperties(
        Map<Integer, String> personalCodeKeys,
        @DefaultValue("1") int personalCodeKeyActive) {

    static final int KEY_BYTES = 32;
    static final int MIN_VERSION = 1;
    static final int MAX_VERSION = 255;

    public PersonalCodeKeyProperties {
        if (personalCodeKeys == null || personalCodeKeys.isEmpty()) {
            throw new IllegalArgumentException("jg4seasons.auth.personal-code-keys가 없다(환경 변수로 설정)");
        }
        personalCodeKeys.forEach((version, key) -> {
            requireVersion(version);
            if (decode(version, key).length != KEY_BYTES) {
                throw new IllegalArgumentException(
                        "jg4seasons.auth.personal-code-keys[" + version + "]가 " + KEY_BYTES + "바이트가 아니다");
            }
        });
        if (!personalCodeKeys.containsKey(personalCodeKeyActive)) {
            throw new IllegalArgumentException(
                    "jg4seasons.auth.personal-code-key-active(" + personalCodeKeyActive + ")의 키가 없다");
        }
        personalCodeKeys = Map.copyOf(personalCodeKeys);
    }

    /** 버전 → 키 바이트. 생성자에서 검사를 마친 값이다 */
    Map<Integer, byte[]> decodedKeys() {
        Map<Integer, byte[]> keys = new TreeMap<>();
        personalCodeKeys.forEach((version, key) -> keys.put(version, decode(version, key)));
        return keys;
    }

    private static void requireVersion(Integer version) {
        if (version == null || version < MIN_VERSION || version > MAX_VERSION) {
            throw new IllegalArgumentException("jg4seasons.auth.personal-code-keys의 버전은 " + MIN_VERSION + "~"
                    + MAX_VERSION + "이어야 한다: " + version);
        }
    }

    private static byte[] decode(int version, String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("jg4seasons.auth.personal-code-keys[" + version + "]가 비어 있다(환경 변수로 설정)");
        }
        try {
            return Base64.getDecoder().decode(key.strip());
        } catch (IllegalArgumentException e) {
            // 원래 예외 메시지에 잘못된 글자가 들어갈 수 있어 붙이지 않는다
            throw new IllegalArgumentException("jg4seasons.auth.personal-code-keys[" + version + "]가 base64가 아니다");
        }
    }

    /** 키가 로그·예외 메시지에 찍히지 않게 */
    @Override
    public String toString() {
        return "PersonalCodeKeyProperties[versions=" + new TreeMap<>(personalCodeKeys).keySet() + ", active="
                + personalCodeKeyActive + "]";
    }
}
