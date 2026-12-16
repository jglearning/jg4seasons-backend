package com.jglearning.jg4seasons.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 한 번의 변경은 퇴원이거나 되살리기이거나 둘 다 아님(ADR 0057) — 둘 다 참이면 호출자가 감사를 둘 다 남긴다 */
class StudentChangeResultTest {

    @Test
    void 퇴원과_되살리기가_함께_참인_변경_결과는_만들_수_없다() {
        assertThatThrownBy(() -> new StudentChangeResult(null, true, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 하나만_참이거나_둘_다_거짓이면_만든다() {
        assertThat(new StudentChangeResult(null, true, false).deactivated()).isTrue();
        assertThat(new StudentChangeResult(null, false, true).reactivated()).isTrue();
        assertThat(new StudentChangeResult(null, false, false).deactivated()).isFalse();
    }
}
