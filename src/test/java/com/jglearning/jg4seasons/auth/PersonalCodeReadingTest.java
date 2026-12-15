package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 판정 결과는 코드와 실패 이유 중 하나만 가진다 — "풀렸는데 번호 없음"이나 평문을 쥔 실패 값이 생기지 않게 */
class PersonalCodeReadingTest {

    @Test
    void 코드와_이유가_둘_다_없거나_둘_다_있으면_거부하고_값을_드러내지_않는다() {
        assertThatThrownBy(() -> new PersonalCodeReader.Reading(null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PersonalCodeReader.Reading("0420", PersonalCodeReader.Problem.MISSING))
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .doesNotContain("0420");
    }

    @Test
    void 성공과_실패는_하나씩만_가진다() {
        assertThat(PersonalCodeReader.Reading.ok("0420").readable()).isTrue();
        assertThat(PersonalCodeReader.Reading.failed(PersonalCodeReader.Problem.TAMPERED)
                        .readable())
                .isFalse();
        assertThat(PersonalCodeReader.Reading.ok("0420").toString()).doesNotContain("0420");
    }
}
