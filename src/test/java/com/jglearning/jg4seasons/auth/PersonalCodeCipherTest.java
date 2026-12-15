package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 개인 코드 AES-GCM(ADR 0054): 행마다 새 nonce, AAD = personal_code:userId, 키 버전으로 읽기. */
class PersonalCodeCipherTest {

    static final String PEPPER = "test-pepper-0123456789abcdef0123456789";
    static final String KEY_1 = PersonalCodeKeyPropertiesTest.KEY_1;
    static final String KEY_2 = PersonalCodeKeyPropertiesTest.KEY_2;

    static AuthProperties auth(String pepper) {
        return new AuthProperties(
                pepper, "test-jwt-secret-0123456789abcdef0123", false, null, Duration.ofSeconds(10), 5);
    }

    static PersonalCodeCipher cipher(Map<Integer, String> keys, int active) {
        return new PersonalCodeCipher(new PersonalCodeKeyProperties(keys, active), auth(PEPPER));
    }

    final PersonalCodeCipher cipher = cipher(Map.of(1, KEY_1, 2, KEY_2), 2);

    @Test
    void 암호화한_코드를_같은_학생으로_풀면_그대로다() {
        SealedCode sealed = cipher.seal(301, "0420");
        assertThat(cipher.open(301, sealed)).isEqualTo("0420");
    }

    @Test
    void 활성_버전으로_쓰고_길이는_32바이트다() {
        SealedCode sealed = cipher.seal(301, "0420");
        assertThat(sealed.keyVersion()).isEqualTo(2);
        // nonce 12 + 암호문 4 + 태그 16 — code_cipher VARBINARY(64) 안
        assertThat(sealed.bytes()).hasSize(32);
    }

    @Test
    void 같은_코드를_두_번_암호화하면_암호문이_다르다() {
        // nonce가 행마다 새로 — 같은 키·nonce를 다시 쓰면 GCM이 깨진다
        assertThat(cipher.seal(301, "0420").bytes())
                .isNotEqualTo(cipher.seal(301, "0420").bytes());
    }

    @Test
    void 다른_학생으로_풀면_실패한다() {
        // 다른 학생 행에 암호문을 옮겨 붙인 장면: AAD가 달라 태그 검증 실패
        SealedCode sealed = cipher.seal(301, "0420");
        assertThatThrownBy(() -> cipher.open(302, sealed))
                .isInstanceOf(PersonalCodeUnreadableException.class)
                .extracting(e -> ((PersonalCodeUnreadableException) e).reason())
                .isEqualTo(PersonalCodeUnreadableException.Reason.TAMPERED);
    }

    @Test
    void 한_바이트를_바꾸면_실패한다() {
        SealedCode sealed = cipher.seal(301, "0420");
        byte[] bytes = sealed.bytes();
        bytes[bytes.length - 1] ^= 1;
        assertThatThrownBy(() -> cipher.open(301, new SealedCode(bytes, sealed.keyVersion())))
                .isInstanceOf(PersonalCodeUnreadableException.class);
    }

    @Test
    void 길이가_틀린_암호문은_실패한다() {
        assertThatThrownBy(() -> cipher.open(301, new SealedCode(new byte[10], 2)))
                .isInstanceOf(PersonalCodeUnreadableException.class)
                .extracting(e -> ((PersonalCodeUnreadableException) e).reason())
                .isEqualTo(PersonalCodeUnreadableException.Reason.TAMPERED);
    }

    @Test
    void 모르는_키_버전은_실패한다() {
        SealedCode sealed = cipher.seal(301, "0420");
        assertThatThrownBy(() -> cipher.open(301, new SealedCode(sealed.bytes(), 7)))
                .isInstanceOf(PersonalCodeUnreadableException.class)
                .extracting(e -> ((PersonalCodeUnreadableException) e).reason())
                .isEqualTo(PersonalCodeUnreadableException.Reason.UNKNOWN_KEY_VERSION);
    }

    @Test
    void 옛_버전_키로_쓴_것을_활성_버전이_바뀐_뒤에도_읽는다() {
        SealedCode old = cipher(Map.of(1, KEY_1), 1).seal(301, "0420");
        assertThat(old.keyVersion()).isEqualTo(1);
        assertThat(cipher.open(301, old)).isEqualTo("0420");
    }

    @Test
    void 다른_키로_쓴_같은_버전은_실패한다() {
        SealedCode other = cipher(Map.of(2, KEY_1), 2).seal(301, "0420");
        assertThatThrownBy(() -> cipher.open(301, other)).isInstanceOf(PersonalCodeUnreadableException.class);
    }

    @Test
    void 예외_메시지에_평문이_없다() {
        SealedCode sealed = cipher.seal(301, "0420");
        assertThatThrownBy(() -> cipher.open(302, sealed)).message().doesNotContain("0420");
    }

    @Test
    void 형식이_틀린_코드는_암호화하지_않는다() {
        assertThatThrownBy(() -> cipher.seal(301, "420"))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain("420");
    }

    @Test
    void 암호화_키가_pepper와_같으면_만들지_않는다() {
        // pepper와 같은 값이면 비밀값을 둘로 나눈 의미가 없다
        String pepperAsKey =
                Base64.getEncoder().encodeToString(PEPPER.substring(0, 32).getBytes());
        String samePepper = PEPPER.substring(0, 32);
        assertThatThrownBy(() -> new PersonalCodeCipher(
                        new PersonalCodeKeyProperties(Map.of(1, pepperAsKey), 1), auth(samePepper)))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain(samePepper);
    }

    @Test
    void 같은_base64_문자열을_pepper와_키에_함께_넣으면_만들지_않는다() {
        // 흔한 실수: 한 번 만든 무작위 값을 두 환경 변수에 함께 붙여 넣기
        assertThatThrownBy(
                        () -> new PersonalCodeCipher(new PersonalCodeKeyProperties(Map.of(1, KEY_1), 1), auth(KEY_1)))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain(KEY_1);
    }

    @Test
    void SealedCode는_바이트를_복사해_보관한다() {
        byte[] bytes = cipher.seal(301, "0420").bytes();
        SealedCode sealed = new SealedCode(bytes, 2);
        byte[] before = Arrays.copyOf(bytes, bytes.length);
        bytes[0] ^= 1;
        assertThat(sealed.bytes()).isEqualTo(before);
        assertThat(sealed.toString()).doesNotContain(Arrays.toString(before));
    }
}
