package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 실행 수가 실행 기록·추가 실행 결과·흔들림에서 서로 맞는지 */
class RunRecordTest {

    private static final List<CellOutcome> NO_CELLS = List.of();

    @Test
    void 추가_실행_번호가_2부터_이어지지_않으면_거부() {
        assertThatThrownBy(() -> record(3, List.of(pass(2), pass(2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("번호");
        assertThatThrownBy(() -> record(3, List.of(pass(3), pass(2)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 반복_횟수가_1에서_5_밖이면_거부() {
        assertThatThrownBy(() -> record(6, passes(6))).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> record(5, passes(5))).doesNotThrowAnyException();
    }

    @Test
    void 추가_실행_결과_수가_기록과_다르면_거부() {
        RunRecord record = record(3, passes(3));

        assertThatThrownBy(() -> result(record, List.of(extra(2)), stability(3)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("추가 실행");
    }

    @Test
    void 추가_실행_결과_번호가_기록과_다르면_거부() {
        RunRecord record = record(3, passes(3));

        assertThatThrownBy(() -> result(record, List.of(extra(3), extra(2)), stability(3)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 흔들림의_실행_수가_기록과_다르면_거부() {
        RunRecord record = record(3, passes(3));

        assertThatThrownBy(() -> result(record, List.of(extra(2), extra(3)), stability(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("흔들림");
    }

    @Test
    void 실행_수가_모두_맞으면_만든다() {
        RunRecord record = record(3, passes(3));

        assertThatCode(() -> result(record, List.of(extra(2), extra(3)), stability(3)))
                .doesNotThrowAnyException();
    }

    private static RunResult result(RunRecord record, List<PassResult> extras, Stability stability) {
        return new RunResult(record, NO_CELLS, Metrics.compute(NO_CELLS), List.of(), extras, stability);
    }

    private static PassResult extra(int n) {
        return new PassResult(n, NO_CELLS, Metrics.compute(NO_CELLS), List.of());
    }

    private static Stability stability(int passes) {
        return new Stability(passes, 0, Set.of(), List.of(), 0, 0, 0, 0);
    }

    private static List<RunRecord.PassRecord> passes(int passes) {
        List<RunRecord.PassRecord> list = new ArrayList<>();
        for (int n = 2; n <= passes; n++) {
            list.add(pass(n));
        }
        return list;
    }

    private static RunRecord.PassRecord pass(int n) {
        return new RunRecord.PassRecord(n, Map.of("m", 1), "v1", Map.of());
    }

    private static RunRecord record(int passes, List<RunRecord.PassRecord> extraPasses) {
        return new RunRecord(
                "requested",
                Map.of("m", 1),
                "1600",
                "v1",
                "unset",
                "low",
                "precheck",
                1,
                List.of("B"),
                "smoke",
                passes,
                10,
                1,
                3.0,
                15.0,
                0.0,
                1,
                0,
                Map.of(),
                extraPasses,
                "2026-12-12T10:00:00Z");
    }
}
