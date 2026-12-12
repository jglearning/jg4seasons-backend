package com.jglearning.gradingeval.compare;

import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.CORRECT;
import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.UNCLEAR;
import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.WRONG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RunComparisonTest {

    @Test
    void A에서만_맞은_칸과_B에서만_맞은_칸을_센다() {
        RunCells a = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT), // 둘 다 맞음
                cell("p1", 2, Label.CORRECT, null, "soon", "soon", CORRECT), // A만
                cell("p1", 3, Label.CORRECT, null, "rope", "rop", WRONG), // B만
                cell("p1", 4, Label.CORRECT, null, "shy", "sy", WRONG)); // 둘 다 틀림
        RunCells b = run(
                "v2",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cell("p1", 2, Label.CORRECT, null, "soon", "zoon", WRONG),
                cell("p1", 3, Label.CORRECT, null, "rope", "rope", CORRECT),
                cell("p1", 4, Label.CORRECT, null, "shy", "syh", WRONG));

        Comparison c = RunComparison.compare(a, b);

        assertThat(c.both()).isEqualTo(1);
        assertThat(c.onlyA()).isEqualTo(1);
        assertThat(c.onlyB()).isEqualTo(1);
        assertThat(c.neither()).isEqualTo(1);
    }

    @Test
    void 같은_버전_두_번_실행의_결과가_달라진_칸_수() {
        RunCells a = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cell("p1", 2, Label.CORRECT, null, "shy", "sy", WRONG),
                cell("p1", 3, Label.CORRECT, null, "rope", null, UNCLEAR));
        RunCells b = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", " Cake ", CORRECT), // 정규화하면 같음
                cell("p1", 2, Label.CORRECT, null, "shy", "syh", WRONG), // 결과는 같고 읽은 글자가 다름
                cell("p1", 3, Label.CORRECT, null, "rope", "rope", CORRECT)); // 결과가 다름

        assertThat(RunComparison.compare(a, b).changedResult()).isEqualTo(2);
    }

    @Test
    void 평가셋_이름이_다르면_거부() {
        RunCells a = run("v1", cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT));
        RunCells b = new RunCells("zerostep", 1, "m", "v1", a.cells(), Set.of());

        assertThatThrownBy(() -> RunComparison.compare(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("평가셋이 다름");
    }

    @Test
    void 평가셋_버전이_다르면_거부() {
        RunCells a = run("v1", cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT));
        RunCells b = new RunCells("precheck", 2, "m", "v1", a.cells(), Set.of());

        assertThatThrownBy(() -> RunComparison.compare(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("평가셋이 다름");
    }

    @Test
    void 한쪽이_실패한_사진의_칸은_양쪽에서_빼고_건수를_낸다() {
        RunCells a = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cell("p2", 1, Label.CORRECT, null, "soon", "soon", CORRECT));
        RunCells b = new RunCells(
                "precheck",
                1,
                "m",
                "v1",
                List.of(cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT)),
                Set.of("p2"));

        Comparison c = RunComparison.compare(a, b);

        assertThat(c.both()).isEqualTo(1);
        assertThat(c.excludedPhotos()).containsExactly("p2");
    }

    @Test
    void 그_밖의_칸_목록_차이는_거부() {
        RunCells a = run("v1", cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT));
        RunCells b = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cell("p1", 2, Label.CORRECT, null, "soon", "soon", CORRECT));

        assertThatThrownBy(() -> RunComparison.compare(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("칸 목록이 다름");
    }

    @Test
    void 비교_결과에_양쪽_모델과_프롬프트_버전이_있다() {
        RunCells a = new RunCells(
                "precheck",
                1,
                "model-a",
                "v1",
                List.of(cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT)),
                Set.of());
        RunCells b = new RunCells(
                "precheck",
                1,
                "model-b",
                "v2",
                List.of(cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT)),
                Set.of());

        Comparison c = RunComparison.compare(a, b);

        assertThat(c.a()).isEqualTo(new RunLabel("model-a", "v1"));
        assertThat(c.b()).isEqualTo(new RunLabel("model-b", "v2"));
    }

    @Test
    void 고쳐_읽은_건수와_B에서만_고쳐_읽은_칸을_낸다() {
        RunCells a = run(
                "v1",
                cell("p1", 1, Label.WRONG, "cave", "cake", "cake", CORRECT), // A도 B도 고쳐 읽음
                cell("p1", 2, Label.WRONG, "zoon", "soon", "zoon", WRONG), // B만 고쳐 읽음
                cell("p1", 3, Label.WRONG, "wottle", "bottle", "bottle", CORRECT)); // A만 고쳐 읽음
        RunCells b = run(
                "v2",
                cell("p1", 1, Label.WRONG, "cave", "cake", "cake", CORRECT),
                cell("p1", 2, Label.WRONG, "zoon", "soon", "Soon", CORRECT),
                cell("p1", 3, Label.WRONG, "wottle", "bottle", "wottle", WRONG));

        Comparison c = RunComparison.compare(a, b);

        assertThat(c.correctedA()).isEqualTo(2);
        assertThat(c.correctedB()).isEqualTo(2);
        assertThat(c.correctedOnlyB()).containsExactly(new CorrectedCell("p1", "B", 2, "zoon", "Soon"));
    }

    @Test
    void 인쇄된_첫_글자_문항에서_B만_고쳐_읽은_칸도_목록에_든다() {
        CellOutcome a = new CellOutcome(
                "p1", "B", 17, Label.WRONG, "ravl", "gravel", List.of(), "g", "ravl", false, WRONG, List.of());
        CellOutcome b = new CellOutcome(
                "p1", "B", 17, Label.WRONG, "ravl", "gravel", List.of(), "g", "ravel", false, CORRECT, List.of());

        Comparison c = RunComparison.compare(run("v1", a), run("v2", b));

        assertThat(c.correctedB()).isEqualTo(1);
        assertThat(c.correctedOnlyB()).extracting(CorrectedCell::readB).containsExactly("ravel");
    }

    @Test
    void 같은_버전인데_라벨이_다르면_거부() {
        RunCells a = run("v1", cell("p1", 3, Label.WRONG, "cak", "cake", "cake", CORRECT));
        RunCells b = run("v1", cell("p1", 3, Label.CORRECT, null, "cake", "cake", CORRECT));

        assertThatThrownBy(() -> RunComparison.compare(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("라벨이 다름")
                .hasMessageContaining("p1 3번");
    }

    @Test
    void 같은_버전인데_쓴_글자가_다르면_거부() {
        RunCells a = run("v1", cell("p1", 3, Label.WRONG, "cak", "cake", "cak", WRONG));
        RunCells b = run("v1", cell("p1", 3, Label.WRONG, "cakk", "cake", "cak", WRONG));

        assertThatThrownBy(() -> RunComparison.compare(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("라벨이 다름");
    }

    @Test
    void A_D와_illegible은_비교에서_빠진다() {
        RunCells a = run(
                "v1",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cellIn("p2", "D", 1, Label.CORRECT, "indy", "windy", "indy", WRONG),
                cell("p1", 2, Label.ILLEGIBLE, null, "soon", "n", WRONG));
        RunCells b = run(
                "v2",
                cell("p1", 1, Label.CORRECT, null, "cake", "cake", CORRECT),
                cellIn("p2", "D", 1, Label.CORRECT, "indy", "windy", "windy", CORRECT),
                cell("p1", 2, Label.ILLEGIBLE, null, "soon", "soon", CORRECT));

        Comparison c = RunComparison.compare(a, b);

        assertThat(c.both() + c.onlyA() + c.onlyB() + c.neither()).isEqualTo(1);
        assertThat(c.changedResult()).isZero();
    }

    // --- 도우미 ---

    private static RunCells run(String promptVersion, CellOutcome... cells) {
        return new RunCells("precheck", 1, "m", promptVersion, List.of(cells), Set.of());
    }

    private static CellOutcome cell(
            String photo, int no, Label label, String written, String answer, String read, AnswerResult result) {
        return cellIn(photo, "B", no, label, written, answer, read, result);
    }

    private static CellOutcome cellIn(
            String photo,
            String section,
            int no,
            Label label,
            String written,
            String answer,
            String read,
            AnswerResult result) {
        return new CellOutcome(
                photo,
                section,
                no,
                label,
                written,
                answer,
                List.of(),
                null,
                read,
                result == UNCLEAR,
                result,
                List.of());
    }
}
