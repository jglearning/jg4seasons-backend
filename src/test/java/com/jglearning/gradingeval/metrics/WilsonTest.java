package com.jglearning.gradingeval.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class WilsonTest {

    @Test
    void 오류_0건이면_189칸에서_상한이_2퍼센트_이하() {
        assertThat(Wilson.upper(0, 189)).isLessThanOrEqualTo(0.02);
        assertThat(Wilson.upper(0, 188)).isGreaterThan(0.02);
    }

    @Test
    void 경계에_걸리지_않는_값으로_식을_확인한다() {
        // 0건 상한 = z²/(n + z²), z = 1.959964
        assertThat(Wilson.upper(0, 189)).isCloseTo(0.0199203, within(1e-6));
    }

    @Test
    void 오류_0건이면_765칸에서_상한이_0_5퍼센트_이하() {
        assertThat(Wilson.upper(0, 765)).isLessThanOrEqualTo(0.005);
        assertThat(Wilson.upper(0, 764)).isGreaterThan(0.005);
    }

    @Test
    void 하한은_점수_구간_식() {
        assertThat(Wilson.lower(54, 60)).isCloseTo(0.7985, within(0.0001));
        assertThat(Wilson.lower(0, 10)).isEqualTo(0.0);
        assertThat(Wilson.upper(10, 10)).isCloseTo(1.0, within(1e-12));
    }

    @Test
    void n이_0이면_예외() {
        assertThatThrownBy(() -> Wilson.upper(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Wilson.lower(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void x가_범위_밖이면_예외() {
        assertThatThrownBy(() -> Wilson.upper(11, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Wilson.lower(-1, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
