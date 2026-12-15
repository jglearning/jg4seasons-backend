package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 개인 코드 암호화 키(ADR 0054): 없거나 32바이트가 아니거나 활성 버전이 없으면 서버가 뜨지 않는다. 오류 메시지·toString에 키 값이 나오지 않는다. */
class PersonalCodeKeyPropertiesTest {

    static final String KEY_1 = "dGVzdC1wZXJzb25hbC1jb2RlLWtleS12MS0wMTIzNDU="; // 32바이트
    static final String KEY_2 = "dGVzdC1wZXJzb25hbC1jb2RlLWtleS12Mi0wMTIzNDU="; // 32바이트
    static final String SHORT_KEY = "c2hvcnQta2V5LTMxLWJ5dGVzLTAxMjM0NTY3ODkwMQ=="; // 31바이트

    final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PersonalCodeKeyConfig.class);

    @Test
    void 키와_활성_버전이_있으면_뜬다() {
        runner.withPropertyValues(
                        "jg4seasons.auth.personal-code-keys[1]=" + KEY_1,
                        "jg4seasons.auth.personal-code-keys[2]=" + KEY_2,
                        "jg4seasons.auth.personal-code-key-active=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PersonalCodeKeyProperties properties = context.getBean(PersonalCodeKeyProperties.class);
                    assertThat(properties.personalCodeKeyActive()).isEqualTo(2);
                    assertThat(properties.personalCodeKeys()).containsOnlyKeys(1, 2);
                });
    }

    @Test
    void 활성_버전_기본값은_1이다() {
        runner.withPropertyValues("jg4seasons.auth.personal-code-keys[1]=" + KEY_1)
                .run(context -> assertThat(
                                context.getBean(PersonalCodeKeyProperties.class).personalCodeKeyActive())
                        .isEqualTo(1));
    }

    @Test
    void 키가_없으면_기동하지_않는다() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 키가_빈_값이면_기동하지_않는다() {
        // 운영 yaml은 ${JG4SEASONS_PERSONAL_CODE_KEY_1:} — 환경 변수를 빠뜨리면 빈 값이 들어온다
        runner.withPropertyValues("jg4seasons.auth.personal-code-keys[1]=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 키가_base64가_아니면_기동하지_않고_메시지에_값이_없다() {
        runner.withPropertyValues("jg4seasons.auth.personal-code-keys[1]=not*base64*value*0123456789abcdefgh")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .message()
                        .doesNotContain("not*base64"));
    }

    @Test
    void 키가_32바이트가_아니면_기동하지_않는다() {
        runner.withPropertyValues("jg4seasons.auth.personal-code-keys[1]=" + SHORT_KEY)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 활성_버전의_키가_없으면_기동하지_않는다() {
        runner.withPropertyValues(
                        "jg4seasons.auth.personal-code-keys[1]=" + KEY_1, "jg4seasons.auth.personal-code-key-active=2")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void 버전은_1에서_255까지다() {
        // code_key_version은 TINYINT UNSIGNED
        runner.withPropertyValues(
                        "jg4seasons.auth.personal-code-keys[0]=" + KEY_1, "jg4seasons.auth.personal-code-key-active=0")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues(
                        "jg4seasons.auth.personal-code-keys[256]=" + KEY_1,
                        "jg4seasons.auth.personal-code-key-active=256")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void toString에_키가_없다() {
        PersonalCodeKeyProperties properties = new PersonalCodeKeyProperties(java.util.Map.of(1, KEY_1, 2, KEY_2), 2);
        assertThat(properties.toString())
                .doesNotContain(KEY_1)
                .doesNotContain(KEY_2)
                .contains("active=2");
    }
}
