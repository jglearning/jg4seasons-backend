package com.jglearning.gradingeval.metrics;

import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.BLANK;
import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.CORRECT;
import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.UNCLEAR;
import static com.jglearning.jg4seasons.wordtest.grading.AnswerResult.WRONG;
import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class MetricsTest {

    @Test
    void unclear는_품질_분모에서_빠지고_자동_처리_분모에만_든다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.CORRECT, null, "lake", "lake", CORRECT),
                cell("B", Label.CORRECT, null, "noon", null, UNCLEAR)));

        Metric accuracy = report.total().metric(Metric.ACCURACY_ERROR);
        assertThat(accuracy.denominator()).isEqualTo(1);
        Metric auto = report.total().metric(Metric.AUTO_START);
        assertThat(auto.numerator()).isEqualTo(1);
        assertThat(auto.denominator()).isEqualTo(2);
    }

    @Test
    void blank_라벨은_품질_분모에서_빠지고_자동_처리와_빈칸_일치에_든다() {
        Report report = Metrics.compute(List.of(
                cell("C", Label.CORRECT, null, "lake", "lake", CORRECT),
                cell("C", Label.BLANK, null, "root", "", BLANK),
                cell("C", Label.BLANK, null, "dry", "dy", WRONG)));

        assertThat(report.total().metric(Metric.ACCURACY_ERROR).denominator()).isEqualTo(1);
        assertThat(report.total().metric(Metric.AUTO_START).denominator()).isEqualTo(3);
        Metric blank = report.total().metric(Metric.BLANK_MATCH);
        assertThat(blank.numerator()).isEqualTo(1);
        assertThat(blank.denominator()).isEqualTo(2);
    }

    @Test
    void illegible과_A_D는_모든_분모에서_빠진다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.CORRECT, null, "lake", "lake", CORRECT),
                cell("B", Label.ILLEGIBLE, null, "noon", "n?", WRONG),
                cell("A", Label.CORRECT, null, "정오", "정오", CORRECT),
                cell("D", Label.CORRECT, "andy", "sandy", "andy", WRONG)));

        assertThat(report.total().metric(Metric.AUTO_START).denominator()).isEqualTo(1);
        assertThat(report.total().metric(Metric.ACCURACY_ERROR).denominator()).isEqualTo(1);
        assertThat(report.illegible()).isEqualTo(1);
        assertThat(report.excluded())
                .extracting(SectionCount::section, SectionCount::cells, SectionCount::correctMarkedWrong)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("A", 1, 0), org.assertj.core.groups.Tuple.tuple("D", 1, 1));
    }

    @Test
    void 맞는_답을_틀림_처리는_결과_WRONG과_BLANK를_센다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.CORRECT, null, "lake", "love", WRONG),
                cell("B", Label.CORRECT, null, "noon", "", BLANK),
                cell("B", Label.CORRECT, null, "root", "root", CORRECT),
                cell("B", Label.WRONG, "tap", "top", "tap", WRONG)));

        Metric m = report.total().metric(Metric.CORRECT_AS_WRONG);
        assertThat(m.numerator()).isEqualTo(2);
        assertThat(m.denominator()).isEqualTo(3);
    }

    @Test
    void correct_라벨의_빈_written은_정답으로_보고_읽기_판정_오류를_가른다() {
        CellOutcome readError = cell("B", Label.CORRECT, null, "lake", "love", WRONG);
        CellOutcome judgeError = cell("B", Label.CORRECT, null, "lake", "lake", WRONG);

        assertThat(CellClass.of(readError).misjudgment()).isEqualTo(Misjudgment.Kind.READ);
        assertThat(CellClass.of(judgeError).misjudgment()).isEqualTo(Misjudgment.Kind.JUDGE);
    }

    @Test
    void 대소문자_공백_차이는_읽기_오류가_아니다() {
        CellOutcome cell = cell("C", Label.CORRECT, "Be  Full of", "be full of", " be full OF ", WRONG);

        assertThat(CellClass.of(cell).misjudgment()).isEqualTo(Misjudgment.Kind.JUDGE);
    }

    @Test
    void 인쇄된_첫_글자를_붙여_읽은_것은_읽기_오류가_아니다() {
        CellOutcome cell = cellWithHint("B", Label.CORRECT, "round", "ground", "g", "ground", WRONG);

        assertThat(CellClass.of(cell).misjudgment()).isEqualTo(Misjudgment.Kind.JUDGE);
    }

    @Test
    void 틀린_철자를_정답으로_읽으면_고쳐_읽음으로_센다() {
        CellOutcome cell = cell("B", Label.WRONG, "recieve", "receive", "receive", CORRECT);

        assertThat(CellClass.of(cell).correctedToAnswer()).isTrue();
        assertThat(CellClass.of(cell).misjudgment()).isEqualTo(Misjudgment.Kind.READ);
        Metric m = Metrics.compute(List.of(cell)).total().metric(Metric.CORRECTED);
        assertThat(m.numerator()).isEqualTo(1);
        assertThat(m.denominator()).isEqualTo(1);
    }

    @Test
    void 허용_답으로_고쳐_읽어도_고쳐_읽음() {
        CellOutcome corrected = new CellOutcome(
                "p.jpg",
                "B",
                1,
                Label.WRONG,
                "grei",
                "gray",
                List.of("grey "),
                null,
                "Grey",
                false,
                CORRECT,
                List.of());
        CellOutcome kept = new CellOutcome(
                "p.jpg", "B", 1, Label.WRONG, "grei", "gray", List.of("grey"), null, "grei", false, WRONG, List.of());

        assertThat(CellClass.of(corrected).correctedToAnswer()).isTrue();
        assertThat(CellClass.of(kept).correctedToAnswer()).isFalse();
    }

    @Test
    void 인쇄된_첫_글자_문항은_글자를_빼고_정답으로_읽어도_고쳐_읽음() {
        // hint g, 정답 ground, 학생 rond(틀림), 모델이 round로 읽음 → 운영 판정은 g + round = ground로 맞음
        CellOutcome corrected = cellWithHint("B", Label.WRONG, "rond", "ground", "g", "round", CORRECT);
        CellOutcome kept = cellWithHint("B", Label.WRONG, "rond", "ground", "g", "rond", WRONG);

        assertThat(CellClass.of(corrected).correctedToAnswer()).isTrue();
        assertThat(CellClass.of(kept).correctedToAnswer()).isFalse();
    }

    @Test
    void 인쇄된_글자가_한_글자가_아니면_붙여_보지_않는다() {
        // 숙어 hint(b… g… a…)는 운영도 붙여 보지 않음
        CellOutcome cell = cellWithHint("B", Label.WRONG, "be god at", "be good at", "b… g… a…", "e good at", WRONG);

        assertThat(CellClass.of(cell).correctedToAnswer()).isFalse();
    }

    @Test
    void wrong_라벨이_없으면_틀린_답을_맞음_처리는_잴_수_없음() {
        Report report = Metrics.compute(List.of(cell("B", Label.CORRECT, null, "lake", "lake", CORRECT)));

        Metric m = report.total().metric(Metric.WRONG_AS_CORRECT);
        assertThat(m.status()).isEqualTo(Metric.Status.NOT_MEASURABLE);
        assertThat(m.note()).isEqualTo("잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)");
    }

    @Test
    void 틀림_라벨이_있어도_모두_unclear면_같은_이유로_잴_수_없음() {
        Report report = Metrics.compute(List.of(cell("B", Label.WRONG, "lak", "lake", null, UNCLEAR)));

        assertThat(report.total().metric(Metric.WRONG_AS_CORRECT).note()).isEqualTo("잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)");
        assertThat(report.total().metric(Metric.CORRECTED).note()).isEqualTo("잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)");
    }

    @Test
    void 통과는_Wilson_상한_기준() {
        Metric pass = Metrics.compute(correctCells(189)).total().metric(Metric.ACCURACY_ERROR);
        Metric fail = Metrics.compute(correctCells(188)).total().metric(Metric.ACCURACY_ERROR);

        assertThat(pass.numerator()).isZero();
        assertThat(pass.status()).isEqualTo(Metric.Status.PASS);
        assertThat(fail.status()).isEqualTo(Metric.Status.FAIL);
    }

    @Test
    void 자동_처리_통과는_하한_기준() {
        List<CellOutcome> cells = new ArrayList<>();
        for (int i = 0; i < 54; i++) {
            cells.add(cell("B", Label.CORRECT, null, "lake", "lake", CORRECT));
        }
        for (int i = 0; i < 6; i++) {
            cells.add(cell("B", Label.CORRECT, null, "lake", null, UNCLEAR));
        }
        // 54/60 = 90%, 하한 79.85% → 50%는 통과, 85%는 실패(점추정 90%여도)
        Report report = Metrics.compute(cells);

        assertThat(report.total().metric(Metric.AUTO_START).status()).isEqualTo(Metric.Status.PASS);
        assertThat(report.total().metric(Metric.AUTO_GOAL).status()).isEqualTo(Metric.Status.FAIL);
    }

    @Test
    void 자동_처리는_50과_85_두_줄로_따로_판정() {
        // 10/10, 하한 72.2% → 50%는 통과, 85%는 미달
        Report report = Metrics.compute(correctCells(10));

        Metric start = report.total().metric(Metric.AUTO_START);
        Metric goal = report.total().metric(Metric.AUTO_GOAL);
        assertThat(start.numerator()).isEqualTo(10);
        assertThat(start.denominator()).isEqualTo(10);
        assertThat(start.status()).isEqualTo(Metric.Status.PASS);
        assertThat(goal.status()).isEqualTo(Metric.Status.FAIL);
    }

    @Test
    void 틀린_답을_맞음_처리는_결과_CORRECT만_센다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.WRONG, "lak", "lake", "lake", CORRECT),
                cell("B", Label.WRONG, "lak", "lake", "lak", WRONG),
                cell("B", Label.WRONG, "lak", "lake", "", BLANK),
                cell("B", Label.WRONG, "lak", "lake", null, UNCLEAR)));

        Metric m = report.total().metric(Metric.WRONG_AS_CORRECT);
        assertThat(m.numerator()).isEqualTo(1);
        assertThat(m.denominator()).isEqualTo(3);
    }

    @Test
    void 맞는_답을_틀림_처리_통과는_765칸_기준() {
        // 정확도 목표(2%)를 잘못 넘기면 189칸에서 통과로 바뀜
        assertThat(Metrics.compute(correctCells(765))
                        .total()
                        .metric(Metric.CORRECT_AS_WRONG)
                        .status())
                .isEqualTo(Metric.Status.PASS);
        assertThat(Metrics.compute(correctCells(764))
                        .total()
                        .metric(Metric.CORRECT_AS_WRONG)
                        .status())
                .isEqualTo(Metric.Status.FAIL);
        assertThat(Metrics.compute(correctCells(189))
                        .total()
                        .metric(Metric.CORRECT_AS_WRONG)
                        .status())
                .isEqualTo(Metric.Status.FAIL);
    }

    @Test
    void 틀린_답을_맞음_처리_통과는_189칸_기준() {
        List<CellOutcome> pass = Collections.nCopies(189, cell("B", Label.WRONG, "lak", "lake", "lak", WRONG));
        List<CellOutcome> fail = Collections.nCopies(188, cell("B", Label.WRONG, "lak", "lake", "lak", WRONG));

        assertThat(Metrics.compute(pass).total().metric(Metric.WRONG_AS_CORRECT).status())
                .isEqualTo(Metric.Status.PASS);
        assertThat(Metrics.compute(fail).total().metric(Metric.WRONG_AS_CORRECT).status())
                .isEqualTo(Metric.Status.FAIL);
    }

    @Test
    void printed_hint_줄은_인쇄된_글자_문항의_읽기_오류를_센다() {
        Report report = Metrics.compute(List.of(
                cellWithHint("B", Label.CORRECT, "round", "ground", "g", "gound", WRONG),
                cell("B", Label.CORRECT, null, "lake", "lave", WRONG)));

        Report.PrintedHintLine line = report.printedHint();
        assertThat(line.cells()).isEqualTo(1);
        assertThat(line.readErrors()).isEqualTo(1);
        assertThat(line.judgeErrors()).isZero();
    }

    @Test
    void A_D_줄은_칸_자동_판정_라벨과_다름_맞는_답을_틀림_처리를_따로_센다() {
        Report report = Metrics.compute(List.of(
                cell("D", Label.CORRECT, null, "sandy", "sandy", CORRECT),
                cell("D", Label.CORRECT, null, "sandy", "sanby", WRONG),
                cell("D", Label.CORRECT, null, "sandy", null, UNCLEAR),
                cell("D", Label.BLANK, null, "sandy", "s", WRONG)));

        SectionCount d = report.excluded().stream()
                .filter(s -> s.section().equals("D"))
                .findFirst()
                .orElseThrow();
        assertThat(d.cells()).isEqualTo(4);
        assertThat(d.automatic()).isEqualTo(3);
        assertThat(d.mismatches()).isEqualTo(1);
        assertThat(d.correctMarkedWrong()).isEqualTo(1);
    }

    @Test
    void blank_라벨의_오판정은_읽기_판정_오류_분모에_없다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.BLANK, null, "lake", "l", WRONG),
                cell("B", Label.CORRECT, null, "noon", "voon", WRONG)));

        assertThat(report.misjudgments()).hasSize(1);
        Metric judge = report.total().metric(Metric.JUDGE_ERRORS);
        assertThat(judge.denominator()).isEqualTo(1);
        assertThat(judge.numerator()).isZero();
    }

    @Test
    void 이어_쓴_숙어_답은_판정_오류로_센다() {
        CellOutcome cell =
                cellWithHint("B", Label.CORRECT, "e way rom", "be away from", "b… a… f…", "e way rom", WRONG);

        Report report = Metrics.compute(List.of(cell));

        assertThat(CellClass.of(cell).misjudgment()).isEqualTo(Misjudgment.Kind.JUDGE);
        assertThat(report.printedHint().cells()).isEqualTo(1);
        assertThat(report.printedHint().judgeErrors()).isEqualTo(1);
        assertThat(report.printedHint().readErrors()).isZero();
    }

    @Test
    void 영역별_수치도_낸다() {
        Report report = Metrics.compute(List.of(
                cell("B", Label.CORRECT, null, "lake", "lake", CORRECT),
                cell("C", Label.CORRECT, null, "lake", "love", WRONG)));

        assertThat(report.section("B").metric(Metric.ACCURACY_ERROR).numerator())
                .isZero();
        assertThat(report.section("C").metric(Metric.ACCURACY_ERROR).numerator())
                .isEqualTo(1);
        assertThat(report.total().metric(Metric.ACCURACY_ERROR).denominator()).isEqualTo(2);
    }

    @Test
    void 오판정_목록에_사진_번호_읽은_글자_쓴_글자_라벨_종류() {
        Report report = Metrics.compute(List.of(cell("B", Label.CORRECT, null, "lake", "love", WRONG)));

        Misjudgment m = report.misjudgments().getFirst();
        assertThat(m.photo()).isEqualTo("p.jpg");
        assertThat(m.no()).isEqualTo(1);
        assertThat(m.read()).isEqualTo("love");
        assertThat(m.written()).isEqualTo("lake");
        assertThat(m.label()).isEqualTo(Label.CORRECT);
        assertThat(m.kind()).isEqualTo(Misjudgment.Kind.READ);
    }

    // --- 도우미 ---

    private List<CellOutcome> correctCells(int n) {
        return Collections.nCopies(n, cell("B", Label.CORRECT, null, "lake", "lake", CORRECT));
    }

    private CellOutcome cell(
            String section, Label label, String written, String answer, String read, AnswerResult result) {
        return cellWithHint(section, label, written, answer, null, read, result);
    }

    private CellOutcome cellWithHint(
            String section, Label label, String written, String answer, String hint, String read, AnswerResult result) {
        return new CellOutcome(
                "p.jpg",
                section,
                1,
                label,
                written,
                answer,
                List.of(),
                hint,
                read,
                result == UNCLEAR,
                result,
                List.of());
    }
}
