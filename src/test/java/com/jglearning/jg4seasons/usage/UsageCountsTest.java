package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

/** 저장한 행은 고치지 않아 잘못된 수가 들어가면 남는다 — 만들 때 거른다 */
class UsageCountsTest {

    @Test
    void 음수는_거부한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> new UsageCounts(-1, 0, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsageCounts(null, -1, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsageCounts(null, 0, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsageCounts(null, 0, 0, -1));
    }

    @Test
    void 들은_학생이_학생_음원_쌍보다_많으면_거부한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> new UsageCounts(null, 2, 1, 0));
    }

    @Test
    void 재원_수_null과_0은_허용한다() {
        assertThatCode(() -> new UsageCounts(null, 0, 0, 0)).doesNotThrowAnyException();
        assertThatCode(() -> new UsageCounts(0, 1, 1, 5)).doesNotThrowAnyException();
    }
}
