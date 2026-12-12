package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.CorrectedCell;
import com.jglearning.gradingeval.compare.RunLabel;
import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.compare.UnstableCell;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReportWriterTest {

    private static final List<CellOutcome> CELLS = List.of(
            cell("b1.jpg", "B", 1, Label.CORRECT, null, "cake", null, "cove", AnswerResult.WRONG),
            cell("b1.jpg", "B", 2, Label.CORRECT, "ravel", "gravel", "g", "ravel", AnswerResult.CORRECT),
            cell("d1.jpg", "D", 1, Label.CORRECT, "indy", "windy", "w (바람 부는 · 형)", "indy", AnswerResult.WRONG),
            cell("a1.jpg", "A", 1, Label.CORRECT, null, "사과", "명", "사과", AnswerResult.CORRECT));

    @Test
    void 동작_확인이면_기준선_아님을_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        assertThat(md).contains("동작 확인용, 기준선 아님");
        assertThat(ReportWriter.render(result(Purpose.BASELINE, null), null)).doesNotContain("기준선 아님");
    }

    @Test
    void 고정_한계_문구와_축소_차이_문구() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        assertThat(md).contains("같은 사진의 칸은 서로 독립이 아니라(같은 학생 글씨·같은 사진 품질) 구간이 실제보다 좁다");
        assertThat(md).contains("ImageIO");
    }

    @Test
    void 사진별_표에_태그를_그대로() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        assertThat(md).contains("| b1.jpg | B | page=9 | 2 | 1 |");
        assertThat(md).contains("| x1.jpg | B | page=9 | 0 | 0 | REFUSED |");
    }

    @Test
    void 읽기_실패_사진_수를_지표_앞에_요약한다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        String summary = "읽기 실패 사진 1/2장(지표에서 뺌): REFUSED 1";
        assertThat(md).contains(summary).contains("일부 사진만으로 계산한 지표");
        assertThat(md.indexOf(summary)).isLessThan(md.indexOf("## 지표"));
    }

    @Test
    void 잴_수_없는_지표와_A_D_줄과_printed_hint_줄() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        assertThat(md).contains("잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)");
        assertThat(md).contains("판정 문제 미해결(ADR 0052)");
        assertThat(md).contains("| D | 1 | 1 | 1 | 1 |");
        assertThat(md).contains("printed-hint: 1칸, 읽기 오류 0, 판정 오류 0");
    }

    @Test
    void 오판정_목록과_토큰_미집계_사진_수() {
        String md = ReportWriter.render(result(Purpose.SMOKE, null), null);

        assertThat(md).contains("| b1.jpg | B | 1 | cove | cake | correct | wrong | READ |");
        assertThat(md).contains("토큰 미집계 사진 1장(비용 과소)");
    }

    @Test
    void 반복_실행과_이전_실행_비교에_모델_프롬프트_버전과_고쳐_읽기() {
        Stability repeat = new Stability(2, 2, Set.of(), List.of(unstable()), 0, 0, 0, 1);
        Comparison previous = new Comparison(
                new RunLabel("model-a", "v1"),
                new RunLabel("model-b", "v2"),
                1,
                2,
                3,
                4,
                5,
                1,
                2,
                List.of(new CorrectedCell("b1.jpg", "B", 7, "zoon", "soon")),
                Set.of("x1.jpg"));

        String md = ReportWriter.render(result(Purpose.SMOKE, repeat), previous);

        assertThat(md).contains("흔들리는 칸 1(2회 실행)");
        assertThat(md).contains("A = model-a · 프롬프트 v1, B = model-b · 프롬프트 v2");
        assertThat(md).contains("정답 쪽으로 고쳐 읽음: A 1 · B 2");
        assertThat(md).contains("| b1.jpg | B | 7 | zoon | soon |");
        assertThat(md).contains("양쪽에서 뺀 사진: x1.jpg");
    }

    // --- 도우미 ---

    private static RunResult result(Purpose purpose, Stability repeat) {
        RunRecord record = new RunRecord(
                "requested",
                Map.of("m-1", 3),
                "1600",
                "v1",
                "unset",
                "low",
                "precheck",
                1,
                List.of("A", "B", "D"),
                purpose.value(),
                repeat == null ? 1 : 2,
                1000,
                200,
                3.0,
                15.0,
                0.006,
                4,
                1,
                Map.of("x1.jpg", "REFUSED"),
                repeat == null
                        ? List.of()
                        : List.of(new RunRecord.PassRecord(2, Map.of("m-2", 1), "v1", Map.of("b1.jpg", "TIMEOUT"))),
                "2026-12-12T10:00:00Z");
        List<PhotoRow> photos = List.of(
                new PhotoRow("b1.jpg", "B", List.of("page=9"), 2, 1, "m-1", null),
                new PhotoRow("x1.jpg", "B", List.of("page=9"), 0, 0, null, "REFUSED"));
        List<PassResult> extras =
                repeat == null ? List.of() : List.of(new PassResult(2, CELLS, Metrics.compute(CELLS), photos));
        return new RunResult(record, CELLS, Metrics.compute(CELLS), photos, extras, repeat);
    }

    private static UnstableCell unstable() {
        return new UnstableCell(
                "b1.jpg",
                "B",
                1,
                Label.CORRECT,
                "cake",
                List.of("cake", "cove"),
                List.of(AnswerResult.CORRECT, AnswerResult.WRONG),
                1);
    }

    private static CellOutcome cell(
            String photo,
            String section,
            int no,
            Label label,
            String written,
            String answer,
            String hint,
            String read,
            AnswerResult result) {
        return new CellOutcome(
                photo, section, no, label, written, answer, List.of(), hint, read, false, result, List.of());
    }
}
