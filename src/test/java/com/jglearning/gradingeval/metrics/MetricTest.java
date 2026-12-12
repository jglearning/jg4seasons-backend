package com.jglearning.gradingeval.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 지표 한 줄이 서로 맞지 않는 값(목표와 방향, 분모와 상태)을 갖지 못하게 */
class MetricTest {

    @Test
    void 판정_방향이_있는데_목표가_없으면_거부() {
        // 분모 0이면 NOT_MEASURABLE로 지나가다가 데이터가 생기면 언박싱 NPE가 나던 조합
        assertThatThrownBy(() -> Metric.of("x", 0, 0, null, Metric.Direction.ERROR_MAX, "잴 수 없음"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("목표");
    }

    @Test
    void 표시만_하는_지표에_목표가_있으면_거부() {
        assertThatThrownBy(() -> Metric.of("x", 1, 10, 0.5, Metric.Direction.NONE, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("목표");
    }

    @Test
    void 분모가_0인데_통과면_거부() {
        assertThatThrownBy(() -> new Metric(
                        "x",
                        0,
                        0,
                        Double.NaN,
                        Double.NaN,
                        Double.NaN,
                        0.02,
                        Metric.Direction.ERROR_MAX,
                        Metric.Status.PASS,
                        ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("분모");
    }

    @Test
    void 분모가_있는데_잴_수_없음이면_거부() {
        assertThatThrownBy(() -> new Metric(
                        "x", 1, 10, 0.1, 0.0, 0.4, 0.02, Metric.Direction.ERROR_MAX, Metric.Status.NOT_MEASURABLE, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("분모");
    }

    @Test
    void 정상_조합은_만들어진다() {
        assertThat(Metric.of("x", 0, 189, 0.02, Metric.Direction.ERROR_MAX, "").status())
                .isEqualTo(Metric.Status.PASS);
        assertThat(Metric.of("x", 1, 10, null, Metric.Direction.NONE, "").status())
                .isEqualTo(Metric.Status.INFO);
        assertThat(Metric.of("x", 0, 0, null, Metric.Direction.NONE, "잴 수 없음").status())
                .isEqualTo(Metric.Status.NOT_MEASURABLE);
    }
}
