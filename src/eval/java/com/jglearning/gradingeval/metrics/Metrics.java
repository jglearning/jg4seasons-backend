package com.jglearning.gradingeval.metrics;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.manifest.PrintedHint;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 칸 결과 → 지표(이슈 #144 지표 정의).
 *
 * <ul>
 *   <li>집계 영역 B·C. illegible 라벨은 모든 분모에서 제외
 *   <li>품질 지표(정확도·맞는 답 틀림·틀린 답 맞음·고쳐 읽음)는 자동 판정한 correct·wrong 라벨 칸만. unclear와 blank 라벨은 빠짐
 *   <li>자동 처리 비율 분모 = 라벨 있는 모든 칸(blank 포함, unclear 포함)
 * </ul>
 */
public final class Metrics {

    private static final List<String> COUNTED = List.of("B", "C");
    private static final List<String> EXCLUDED = List.of("A", "D");

    private Metrics() {}

    public static Report compute(List<CellOutcome> cells) {
        List<Report.Scope> scopes = new ArrayList<>();
        scopes.add(scope(Report.TOTAL, counted(cells, c -> COUNTED.contains(c.section()))));
        for (String section : COUNTED) {
            scopes.add(scope(section, counted(cells, c -> c.section().equals(section))));
        }
        List<SectionCount> excluded = new ArrayList<>();
        for (String section : EXCLUDED) {
            excluded.add(sectionCount(section, counted(cells, c -> c.section().equals(section))));
        }
        int illegible =
                (int) cells.stream().filter(c -> c.label() == Label.ILLEGIBLE).count();
        List<CellOutcome> inScope = counted(cells, c -> COUNTED.contains(c.section()));
        return new Report(scopes, excluded, illegible, printedHint(inScope), misjudgments(inScope));
    }

    /** illegible 제외 + 조건 */
    private static List<CellOutcome> counted(List<CellOutcome> cells, Predicate<CellOutcome> filter) {
        return cells.stream()
                .filter(c -> c.label() != Label.ILLEGIBLE)
                .filter(filter)
                .toList();
    }

    private static Report.Scope scope(String name, List<CellOutcome> cells) {
        int quality = 0, qualityWrong = 0;
        int correctLabels = 0, correctAsWrong = 0;
        int wrongLabels = 0, wrongAsCorrect = 0, corrected = 0;
        int automatic = 0;
        int blankLabels = 0, blankMatched = 0;
        int misjudged = 0, judgeErrors = 0;
        for (CellOutcome cell : cells) {
            CellClass cls = CellClass.of(cell);
            if (cls.automatic()) {
                automatic++;
            }
            if (cell.label() == Label.BLANK) {
                blankLabels++;
                if (cell.result() == AnswerResult.BLANK) {
                    blankMatched++;
                }
                continue;
            }
            if (!cls.automatic()) {
                continue;
            }
            quality++;
            if (!cls.matchesLabel()) {
                qualityWrong++;
            }
            if (cls.misjudgment() != Misjudgment.Kind.NONE) {
                misjudged++;
                if (cls.misjudgment() == Misjudgment.Kind.JUDGE) {
                    judgeErrors++;
                }
            }
            if (cell.label() == Label.CORRECT) {
                correctLabels++;
                if (cell.result() == AnswerResult.WRONG || cell.result() == AnswerResult.BLANK) {
                    correctAsWrong++;
                }
            } else if (cell.label() == Label.WRONG) {
                wrongLabels++;
                if (cell.result() == AnswerResult.CORRECT) {
                    wrongAsCorrect++;
                }
                if (cls.correctedToAnswer()) {
                    corrected++;
                }
            }
        }
        List<Metric> metrics = List.of(
                Metric.of(
                        Metric.ACCURACY_ERROR,
                        qualityWrong,
                        quality,
                        Metric.ACCURACY_ERROR_TARGET,
                        Metric.Direction.ERROR_MAX,
                        "잴 수 없음(분모 0: 자동 판정한 맞음·틀림 라벨 칸 없음)"),
                Metric.of(
                        Metric.CORRECT_AS_WRONG,
                        correctAsWrong,
                        correctLabels,
                        Metric.CORRECT_AS_WRONG_TARGET,
                        Metric.Direction.ERROR_MAX,
                        "잴 수 없음(분모 0: 자동 판정한 맞음 라벨 칸 없음)"),
                Metric.of(
                        Metric.WRONG_AS_CORRECT,
                        wrongAsCorrect,
                        wrongLabels,
                        Metric.WRONG_AS_CORRECT_TARGET,
                        Metric.Direction.ERROR_MAX,
                        "잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)"),
                Metric.of(
                        Metric.AUTO_START,
                        automatic,
                        cells.size(),
                        Metric.AUTO_START_TARGET,
                        Metric.Direction.RATE_MIN,
                        "잴 수 없음(분모 0: 라벨 있는 칸 없음)"),
                Metric.of(
                        Metric.AUTO_GOAL,
                        automatic,
                        cells.size(),
                        Metric.AUTO_GOAL_TARGET,
                        Metric.Direction.RATE_MIN,
                        "잴 수 없음(분모 0: 라벨 있는 칸 없음)"),
                Metric.of(
                        Metric.BLANK_MATCH, blankMatched, blankLabels, null, Metric.Direction.NONE, "잴 수 없음(빈칸 라벨 0)"),
                Metric.of(
                        Metric.CORRECTED,
                        corrected,
                        wrongLabels,
                        null,
                        Metric.Direction.NONE,
                        "잴 수 없음(분모 0: 자동 판정한 틀림 라벨 칸 없음)"),
                Metric.of(Metric.JUDGE_ERRORS, judgeErrors, misjudged, null, Metric.Direction.NONE, "오판정 없음"));
        return new Report.Scope(name, metrics);
    }

    private static SectionCount sectionCount(String section, List<CellOutcome> cells) {
        int automatic = 0, mismatches = 0, correctAsWrong = 0;
        for (CellOutcome cell : cells) {
            CellClass cls = CellClass.of(cell);
            if (cls.automatic()) {
                automatic++;
            }
            if (cls.misjudgment() != Misjudgment.Kind.NONE) {
                mismatches++;
            }
            if (cell.label() == Label.CORRECT
                    && (cell.result() == AnswerResult.WRONG || cell.result() == AnswerResult.BLANK)) {
                correctAsWrong++;
            }
        }
        return new SectionCount(section, cells.size(), automatic, mismatches, correctAsWrong);
    }

    private static Report.PrintedHintLine printedHint(List<CellOutcome> cells) {
        int count = 0, read = 0, judge = 0;
        for (CellOutcome cell : cells) {
            if (!PrintedHint.isPrinted(cell.section(), cell.hint())) {
                continue;
            }
            count++;
            switch (CellClass.of(cell).misjudgment()) {
                case READ -> read++;
                case JUDGE -> judge++;
                case NONE -> {}
            }
        }
        return new Report.PrintedHintLine(count, read, judge);
    }

    private static List<Misjudgment> misjudgments(List<CellOutcome> cells) {
        List<Misjudgment> list = new ArrayList<>();
        for (CellOutcome cell : cells) {
            Misjudgment.Kind kind = CellClass.of(cell).misjudgment();
            if (kind != Misjudgment.Kind.NONE) {
                list.add(new Misjudgment(
                        cell.photo(),
                        cell.section(),
                        cell.no(),
                        cell.read(),
                        cell.referenceWritten(),
                        cell.label(),
                        cell.result(),
                        kind));
            }
        }
        return list;
    }
}
