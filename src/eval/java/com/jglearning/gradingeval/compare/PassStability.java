package com.jglearning.gradingeval.compare;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellClass;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Misjudgment;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import com.jglearning.jg4seasons.wordtest.grading.SpellingJudge;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 같은 설정 여러 번 실행에서 흔들리는 칸. 칸 고르기·거부 조건은 {@link RunComparison}과 같아 2회일 때 흔들리는 칸 수 = {@code changedResult}.
 */
public final class PassStability {

    private static final Set<String> COMPARED = Set.of("B", "C");

    private PassStability() {}

    /** @param passes 1회차부터 순서대로, 둘 이상 */
    public static Stability of(List<RunCells> passes) {
        if (passes.size() < 2) {
            throw new IllegalArgumentException("흔들림은 실행이 둘 이상일 때만: " + passes.size());
        }
        RunCells first = passes.get(0);
        for (RunCells other : passes.subList(1, passes.size())) {
            if (!first.setName().equals(other.setName()) || first.setVersion() != other.setVersion()) {
                throw new IllegalArgumentException("평가셋이 다름: " + first.setName() + " v" + first.setVersion() + " / "
                        + other.setName() + " v" + other.setVersion());
            }
        }
        Set<String> excluded = new TreeSet<>();
        passes.forEach(p -> excluded.addAll(p.failedPhotos()));
        List<Map<Key, CellOutcome>> indexed = new ArrayList<>();
        for (RunCells pass : passes) {
            indexed.add(index(pass, excluded));
        }
        Map<Key, CellOutcome> base = indexed.get(0);
        for (int n = 1; n < indexed.size(); n++) {
            if (!base.keySet().equals(indexed.get(n).keySet())) {
                throw new IllegalArgumentException("칸 목록이 다름(실패 사진을 뺀 뒤): 1회차 " + base.size() + "칸, " + (n + 1) + "회차 "
                        + indexed.get(n).size() + "칸");
            }
        }

        List<UnstableCell> unstable = new ArrayList<>();
        int misjudged = 0, misjudgedUnstable = 0, correctUnstable = 0;
        for (Map.Entry<Key, CellOutcome> entry : base.entrySet()) {
            CellOutcome c1 = entry.getValue();
            List<CellOutcome> cells = new ArrayList<>(passes.size());
            for (Map<Key, CellOutcome> map : indexed) {
                CellOutcome c = map.get(entry.getKey());
                if (c.label() != c1.label()
                        || !Objects.equals(c.answer(), c1.answer())
                        || !Objects.equals(c.written(), c1.written())) {
                    throw new IllegalArgumentException(
                            "같은 평가셋 버전인데 라벨이 다름: " + c1.photo() + " " + c1.no() + "번. 라벨을 고쳤으면 setVersion을 올림");
                }
                cells.add(c);
            }
            CellClass cls1 = CellClass.of(c1);
            boolean firstMisjudged = cls1.misjudgment() != Misjudgment.Kind.NONE;
            if (firstMisjudged) {
                misjudged++;
            }
            if (!changed(cells)) {
                continue;
            }
            if (firstMisjudged) {
                misjudgedUnstable++;
            } else if (cls1.automatic() && cls1.matchesLabel()) {
                correctUnstable++;
            }
            List<String> reads = new ArrayList<>(cells.size());
            List<AnswerResult> results = new ArrayList<>(cells.size());
            int misjudgedPasses = 0;
            for (CellOutcome c : cells) {
                reads.add(c.read());
                results.add(c.result());
                if (CellClass.of(c).misjudgment() != Misjudgment.Kind.NONE) {
                    misjudgedPasses++;
                }
            }
            unstable.add(new UnstableCell(
                    c1.photo(),
                    c1.section(),
                    c1.no(),
                    c1.label(),
                    c1.referenceWritten(),
                    reads,
                    results,
                    misjudgedPasses));
        }
        return new Stability(
                passes.size(),
                base.size(),
                excluded,
                unstable,
                misjudged,
                misjudgedUnstable,
                misjudged - misjudgedUnstable,
                correctUnstable);
    }

    /** 결과 또는 정규화한 읽은 글자가 1회차와 하나라도 다름 */
    private static boolean changed(List<CellOutcome> cells) {
        CellOutcome c1 = cells.get(0);
        String read1 = SpellingJudge.normalize(c1.read());
        for (CellOutcome c : cells.subList(1, cells.size())) {
            if (c.result() != c1.result() || !SpellingJudge.normalize(c.read()).equals(read1)) {
                return true;
            }
        }
        return false;
    }

    /** B·C, illegible 제외, 실패 사진 제외. 순서는 실행의 칸 순서 */
    private static Map<Key, CellOutcome> index(RunCells run, Set<String> excluded) {
        Map<Key, CellOutcome> map = new LinkedHashMap<>();
        for (CellOutcome cell : run.cells()) {
            if (!COMPARED.contains(cell.section())
                    || cell.label() == Label.ILLEGIBLE
                    || excluded.contains(cell.photo())) {
                continue;
            }
            if (map.put(new Key(cell.photo(), cell.no()), cell) != null) {
                throw new IllegalArgumentException("같은 칸이 두 번 있음: " + cell.photo() + " " + cell.no() + "번");
            }
        }
        return map;
    }

    private record Key(String photo, int no) {}
}
