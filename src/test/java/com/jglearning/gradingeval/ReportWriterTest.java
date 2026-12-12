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
import java.util.ArrayList;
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
    void 이전_실행_비교에_모델_프롬프트_버전과_고쳐_읽기() {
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

        String md = ReportWriter.render(result(Purpose.SMOKE, null), previous);

        assertThat(md).contains("A = model-a · 프롬프트 v1, B = model-b · 프롬프트 v2");
        assertThat(md).contains("정답 쪽으로 고쳐 읽음: A 1 · B 2");
        assertThat(md).contains("| b1.jpg | B | 7 | zoon | soon |");
        assertThat(md).contains("양쪽에서 뺀 사진: x1.jpg");
    }

    @Test
    void 반복_실행이면_실행별_지표와_최소_최대를_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, threePasses()), null);

        assertThat(md).contains("| 지표 | 1회 | 2회 | 3회 | 최소 ~ 최대 |");
        assertThat(md).contains("| 자동 판정 정확도(오류율) | 50.00% (1/2) | 0.00% (0/2) | 100.00% (2/2) | 0.00% ~ 100.00% |");
        assertThat(md).contains("| 틀린 답을 맞음 처리 | - | - | - | - |");
    }

    @Test
    void 잴_수_없는_실행이_섞이면_그_실행만_빼고_범위를_적는다() {
        Stability two = new Stability(3, 5, Set.of(), List.of(), 0, 0, 0, 0);
        List<CellOutcome> blanks =
                List.of(cell("b1.jpg", "B", 1, Label.BLANK, null, "cake", null, "", AnswerResult.BLANK));
        List<CellOutcome> wrong =
                List.of(cell("b1.jpg", "B", 1, Label.CORRECT, null, "cake", null, "cave", AnswerResult.WRONG));
        RunResult base = result(Purpose.SMOKE, two);
        RunResult mixed = new RunResult(
                base.record(),
                base.cells(),
                base.report(),
                base.photos(),
                List.of(
                        new PassResult(2, blanks, Metrics.compute(blanks), base.photos()),
                        new PassResult(3, wrong, Metrics.compute(wrong), base.photos())),
                two);

        String md = ReportWriter.render(mixed, null);

        assertThat(md).contains("| 자동 판정 정확도(오류율) | 50.00% (1/2) | - | 100.00% (1/1) | 50.00% ~ 100.00% |");
    }

    @Test
    void 비교할_칸은_있고_흔들리는_칸이_없으면_표를_내지_않는다() {
        Stability none = new Stability(2, 4, Set.of(), List.of(), 1, 0, 1, 0);

        String md = ReportWriter.render(result(Purpose.SMOKE, none), null);

        assertThat(md).contains("- 흔들리는 칸 0/4(2회 실행");
        assertThat(md).doesNotContain("| 사진 | 영역 | 번호 | 쓴 글자 | 읽은 글자");
    }

    @Test
    void 빈_문자열_읽기는_빈칸_null은_대시로_적는다() {
        List<UnstableCell> unstable = List.of(
                unstable(1, "cake", List.of("", "cake"), List.of("blank", "correct"), 0),
                unstable(2, "soon", java.util.Arrays.asList(null, "soon"), List.of("unclear", "correct"), 0));
        Stability s = new Stability(2, 2, Set.of(), unstable, 0, 0, 0, 0);

        String md = ReportWriter.render(result(Purpose.SMOKE, s), null);

        assertThat(md).contains("| b1.jpg | B | 1 | cake |  / cake | blank / correct |");
        assertThat(md).contains("| b1.jpg | B | 2 | soon | - / soon | unclear / correct |");
    }

    @Test
    void 흔들리는_칸을_실행별_읽기_결과와_구분으로_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, threePasses()), null);

        assertThat(md).contains("- 흔들리는 칸 3/5(3회 실행, 결과 또는 읽은 글자가 하나라도 다름)");
        assertThat(md).contains("| b1.jpg | B | 1 | cake | cake / cove / cake | correct / wrong / correct | 일부만 틀림 |");
        assertThat(md).contains("| b1.jpg | B | 2 | cove | cove / cave / cove | wrong / wrong / wrong | 매번 틀림 |");
        assertThat(md).contains("| b1.jpg | B | 3 | cup | cup / - / cup | correct / unclear / correct | 틀림 없음 |");
    }

    @Test
    void 오판정_중_흔들리는_칸과_매번_같은_칸_건수를_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, threePasses()), null);

        assertThat(md).contains("- 1회차 오판정 3건 중 흔들리는 칸 2건 · 매번 같은 칸 1건");
    }

    @Test
    void unsure로_보낼_때_걸러지는_오판정과_빠지는_맞은_칸을_나란히_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, threePasses()), null);

        assertThat(md).contains("- 흔들리는 칸을 unsure로 보내면: 걸러지는 1회차 오판정 2건 · 자동 처리에서 빠지는 1회차 맞은 칸 1건");
    }

    @Test
    void 실행마다_응답_모델과_실패를_적는다() {
        String md = ReportWriter.render(result(Purpose.SMOKE, threePasses()), null);

        assertThat(md).contains("- 1회차: 응답 모델 m-1 3장 · 프롬프트 v1 · 읽기 실패 1장(REFUSED 1)");
        assertThat(md).contains("- 2회차: 응답 모델 m-2 1장 · 프롬프트 v1 · 읽기 실패 1장(TIMEOUT 1)");
        assertThat(md).contains("- 3회차: 응답 모델 m-3 2장 · 프롬프트 v1 · 읽기 실패 0장");
    }

    @Test
    void 비교할_칸이_없으면_그렇게_적는다() {
        Stability none = new Stability(2, 0, Set.of("b1.jpg"), List.of(), 0, 0, 0, 0);

        String md = ReportWriter.render(result(Purpose.SMOKE, none), null);

        assertThat(md).contains("- 흔들림: 비교할 칸 없음(모든 실행에서 읽기에 성공한 B·C 사진 없음)");
        assertThat(md).contains("- 흔들림 계산에서 뺀 사진: b1.jpg");
        assertThat(md).doesNotContain("1회차 오판정");
    }

    @Test
    void 두_수에_들지_않는_흔들리는_칸은_그_밖으로_적는다() {
        List<UnstableCell> unstable = List.of(
                unstable(1, "cake", List.of("cove", "cake"), List.of("wrong", "correct"), 1),
                unstable(2, "soon", List.of("soon", "zoon"), List.of("correct", "wrong"), 1),
                unstable(3, "cup", java.util.Arrays.asList(null, "cup"), List.of("unclear", "correct"), 0));
        Stability two = new Stability(2, 3, Set.of(), unstable, 1, 1, 0, 1);

        String md = ReportWriter.render(result(Purpose.SMOKE, two), null);

        assertThat(md).contains("- 흔들리는 칸을 unsure로 보내면: 걸러지는 1회차 오판정 1건 · 자동 처리에서 빠지는 1회차 맞은 칸 1건 · 그 밖 1건");
    }

    @Test
    void 평가셋에_비교할_칸이_없으면_읽기_실패로_적지_않는다() {
        Stability none = new Stability(2, 0, Set.of(), List.of(), 0, 0, 0, 0);

        String md = ReportWriter.render(result(Purpose.SMOKE, none), null);

        assertThat(md).contains("- 흔들림: 비교할 칸 없음(평가셋에 비교 대상 B·C 칸 없음, illegible 제외)");
        assertThat(md).doesNotContain("읽기에 성공한 B·C 사진 없음");
    }

    @Test
    void 반복_1이면_반복_실행_절이_없다() {
        assertThat(ReportWriter.render(result(Purpose.SMOKE, null), null)).doesNotContain("## 반복 실행");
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
                repeat == null ? 1 : repeat.passes(),
                1000,
                200,
                3.0,
                15.0,
                0.006,
                4,
                1,
                Map.of("x1.jpg", "REFUSED"),
                repeat == null ? List.of() : passRecords(repeat.passes()),
                "2026-12-12T10:00:00Z");
        List<PhotoRow> photos = List.of(
                new PhotoRow("b1.jpg", "B", List.of("page=9"), 2, 1, "m-1", null),
                new PhotoRow("x1.jpg", "B", List.of("page=9"), 0, 0, null, "REFUSED"));
        List<PassResult> extras = new ArrayList<>();
        for (int n = 2; repeat != null && n <= repeat.passes(); n++) {
            // 2회차는 B 두 칸 모두 맞음, 3회차는 모두 틀림
            AnswerResult b = n == 2 ? AnswerResult.CORRECT : AnswerResult.WRONG;
            List<CellOutcome> cells = List.of(
                    cell("b1.jpg", "B", 1, Label.CORRECT, null, "cake", null, "cake", b),
                    cell("b1.jpg", "B", 2, Label.CORRECT, "ravel", "gravel", "g", "ravel", b));
            extras.add(new PassResult(n, cells, Metrics.compute(cells), photos));
        }
        return new RunResult(record, CELLS, Metrics.compute(CELLS), photos, extras, repeat);
    }

    private static List<RunRecord.PassRecord> passRecords(int passes) {
        List<RunRecord.PassRecord> records = new ArrayList<>();
        records.add(new RunRecord.PassRecord(2, Map.of("m-2", 1), "v1", Map.of("b1.jpg", "TIMEOUT")));
        if (passes >= 3) {
            records.add(new RunRecord.PassRecord(3, Map.of("m-3", 2), "v1", Map.of()));
        }
        return records;
    }

    /** 3회 실행: 흔들리는 칸 3개(일부만 틀림 · 매번 틀림 · 틀림 없음) */
    private static Stability threePasses() {
        List<UnstableCell> unstable = List.of(
                unstable(1, "cake", List.of("cake", "cove", "cake"), List.of("correct", "wrong", "correct"), 1),
                unstable(2, "cove", List.of("cove", "cave", "cove"), List.of("wrong", "wrong", "wrong"), 3),
                unstable(
                        3,
                        "cup",
                        java.util.Arrays.asList("cup", null, "cup"),
                        List.of("correct", "unclear", "correct"),
                        0));
        return new Stability(3, 5, Set.of(), unstable, 3, 2, 1, 1);
    }

    private static UnstableCell unstable(
            int no, String written, List<String> reads, List<String> results, int misjudged) {
        return new UnstableCell(
                "b1.jpg",
                "B",
                no,
                Label.CORRECT,
                written,
                reads,
                results.stream().map(AnswerResult::fromDb).toList(),
                misjudged);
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
