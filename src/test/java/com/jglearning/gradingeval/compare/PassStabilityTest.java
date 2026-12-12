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

class PassStabilityTest {

    @Test
    void 두_실행에서_흔들리는_칸_수는_RunComparison의_changedResult와_같다() {
        RunCells a = run(
                cell("p1", 1, "cake", "cake", CORRECT),
                cell("p1", 2, "soon", "zoon", WRONG),
                cell("p1", 3, "rope", "rop", WRONG),
                cell("p1", 4, "shy", "shy", CORRECT));
        RunCells b = run(
                cell("p1", 1, "cake", "cake", CORRECT),
                cell("p1", 2, "soon", "soon", CORRECT),
                cell("p1", 3, "rope", "rap", WRONG),
                cell("p1", 4, "shy", null, UNCLEAR));

        Stability s = PassStability.of(List.of(a, b));

        assertThat(s.unstable()).hasSize(RunComparison.compare(a, b).changedResult());
        assertThat(s.unstable()).hasSize(3);
    }

    @Test
    void 세_실행_중_한_번만_읽은_글자가_다르면_흔들리는_칸() {
        Stability s = PassStability.of(List.of(
                run(cell("p1", 1, "cake", "cake", CORRECT)),
                run(cell("p1", 1, "cake", "cake", CORRECT)),
                run(cell("p1", 1, "cake", "cove", WRONG))));

        assertThat(s.passes()).isEqualTo(3);
        assertThat(s.unstable()).singleElement().satisfies(u -> {
            assertThat(u.reads()).containsExactly("cake", "cake", "cove");
            assertThat(u.results()).containsExactly(CORRECT, CORRECT, WRONG);
            assertThat(u.misjudgedPasses()).isEqualTo(1);
        });
    }

    @Test
    void 세_실행_중_가운데만_다르면_흔들리는_칸() {
        Stability s = PassStability.of(List.of(
                run(cell("p1", 1, "cake", "cake", CORRECT)),
                run(cell("p1", 1, "cake", "cove", WRONG)),
                run(cell("p1", 1, "cake", "cake", CORRECT))));

        assertThat(s.unstable()).singleElement().satisfies(u -> {
            assertThat(u.reads()).containsExactly("cake", "cove", "cake");
            assertThat(u.misjudgedPasses()).isEqualTo(1);
        });
    }

    @Test
    void 대소문자와_공백만_다른_읽기는_흔들리지_않는다() {
        Stability s = PassStability.of(
                List.of(run(cell("p1", 1, "cake", "Cake", CORRECT)), run(cell("p1", 1, "cake", " cake ", CORRECT))));

        assertThat(s.unstable()).isEmpty();
        assertThat(s.comparedCells()).isEqualTo(1);
    }

    @Test
    void 매번_틀린_칸은_글자가_바뀌어도_misjudgedPasses가_실행_수() {
        Stability s = PassStability.of(
                List.of(run(cell("p1", 1, "cake", "cove", WRONG)), run(cell("p1", 1, "cake", "cave", WRONG))));

        assertThat(s.unstable())
                .singleElement()
                .satisfies(u -> assertThat(u.misjudgedPasses()).isEqualTo(2));
    }

    @Test
    void 일회차_오판정을_흔들리는_칸과_매번_같은_칸으로_나눈다() {
        RunCells first = run(
                cell("p1", 1, "soon", "zoon", WRONG), // 매번 같음
                cell("p1", 2, "cake", "cove", WRONG), // 흔들림
                cell("p1", 3, "rope", "rop", WRONG), // 흔들림(매번 틀림)
                cell("p1", 4, "shy", "shy", CORRECT));
        RunCells second = run(
                cell("p1", 1, "soon", "zoon", WRONG),
                cell("p1", 2, "cake", "cake", CORRECT),
                cell("p1", 3, "rope", "rap", WRONG),
                cell("p1", 4, "shy", "shy", CORRECT));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.firstMisjudged()).isEqualTo(3);
        assertThat(s.firstMisjudgedUnstable()).isEqualTo(2);
        assertThat(s.firstMisjudgedStable()).isEqualTo(1);
    }

    @Test
    void 흔들리는_칸_중_일회차에_맞게_판정된_칸을_센다() {
        RunCells first = run(
                cell("p1", 1, "cake", "cake", CORRECT), // 맞음 → 흔들림
                cell("p1", 2, "soon", "zoon", WRONG), // 틀림 → 흔들림
                cell("p1", 3, "rope", null, UNCLEAR)); // unclear → 흔들림
        RunCells second = run(
                cell("p1", 1, "cake", "cove", WRONG),
                cell("p1", 2, "soon", "soon", CORRECT),
                cell("p1", 3, "rope", "rope", CORRECT));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.unstable()).hasSize(3);
        assertThat(s.firstCorrectUnstable()).isEqualTo(1);
        assertThat(s.firstMisjudgedUnstable()).isEqualTo(1);
    }

    @Test
    void 한_실행에서라도_실패한_사진은_모든_실행에서_뺀다() {
        RunCells first = run(cell("b1.jpg", 1, "cake", "cake", CORRECT), cell("b2.jpg", 1, "soon", "soon", CORRECT));
        RunCells second = new RunCells(
                "precheck", 1, "m", "v1", List.of(cell("b1.jpg", 1, "cake", "cake", CORRECT)), Set.of("b2.jpg"));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.excludedPhotos()).containsExactly("b2.jpg");
        assertThat(s.comparedCells()).isEqualTo(1);
    }

    @Test
    void 뺀_사진의_일회차_오판정은_세지_않는다() {
        RunCells first = run(cell("b1.jpg", 1, "cake", "cake", CORRECT), cell("b2.jpg", 1, "soon", "zoon", WRONG));
        RunCells second = new RunCells(
                "precheck", 1, "m", "v1", List.of(cell("b1.jpg", 1, "cake", "cake", CORRECT)), Set.of("b2.jpg"));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.comparedCells()).isEqualTo(1);
        assertThat(s.firstMisjudged()).isZero();
    }

    @Test
    void A_D와_illegible은_세지_않는다() {
        RunCells first = run(
                cellIn("a1", "A", 1, Label.CORRECT, "사과", "", AnswerResult.BLANK),
                cellIn("d1", "D", 1, Label.CORRECT, "windy", "indy", WRONG),
                cellIn("p1", "B", 1, Label.ILLEGIBLE, "cake", "cave", WRONG),
                cell("p1", 2, "soon", "soon", CORRECT));
        RunCells second = run(
                cellIn("a1", "A", 1, Label.CORRECT, "사과", "사과", CORRECT),
                cellIn("d1", "D", 1, Label.CORRECT, "windy", "windy", CORRECT),
                cellIn("p1", "B", 1, Label.ILLEGIBLE, "cake", "cake", CORRECT),
                cell("p1", 2, "soon", "soon", CORRECT));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.comparedCells()).isEqualTo(1);
        assertThat(s.unstable()).isEmpty();
    }

    @Test
    void 비교할_칸이_없으면_0칸() {
        RunCells first = run(cell("b1.jpg", 1, "cake", "cake", CORRECT));
        RunCells second = new RunCells("precheck", 1, "m", "v1", List.of(), Set.of("b1.jpg"));

        Stability s = PassStability.of(List.of(first, second));

        assertThat(s.comparedCells()).isZero();
        assertThat(s.unstable()).isEmpty();
        assertThat(s.firstMisjudged()).isZero();
    }

    @Test
    void 평가셋_버전이나_라벨이_다르면_거부() {
        RunCells first = run(cell("p1", 1, "cake", "cake", CORRECT));
        RunCells otherVersion =
                new RunCells("precheck", 2, "m", "v1", List.of(cell("p1", 1, "cake", "cake", CORRECT)), Set.of());
        RunCells otherLabel = run(cellIn("p1", "B", 1, Label.WRONG, "cake", "cake", CORRECT));

        assertThatThrownBy(() -> PassStability.of(List.of(first, otherVersion)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("평가셋이 다름");
        assertThatThrownBy(() -> PassStability.of(List.of(first, otherLabel)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("라벨이 다름");
    }

    @Test
    void 실행이_하나면_거부() {
        assertThatThrownBy(() -> PassStability.of(List.of(run(cell("p1", 1, "cake", "cake", CORRECT)))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static RunCells run(CellOutcome... cells) {
        return new RunCells("precheck", 1, "m", "v1", List.of(cells), Set.of());
    }

    private static CellOutcome cell(String photo, int no, String answer, String read, AnswerResult result) {
        return cellIn(photo, "B", no, Label.CORRECT, answer, read, result);
    }

    private static CellOutcome cellIn(
            String photo, String section, int no, Label label, String answer, String read, AnswerResult result) {
        return new CellOutcome(
                photo, section, no, label, null, answer, List.of(), null, read, result == UNCLEAR, result, List.of());
    }
}
