package com.jglearning.gradingeval.compare;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellClass;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.jg4seasons.wordtest.grading.SpellingJudge;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 두 실행을 같은 칸끼리 비교. 비율만 보면 "A에서 고친 칸 3개, 새로 틀린 칸 3개"가 0으로 보이므로 칸 단위로 센다.
 *
 * <p>평가셋 이름·버전이 다르면 라벨이 다를 수 있어 거부. 같은 버전인데 칸의 라벨·정답·쓴 글자가 다르면(버전을 올리지 않고 고침) 거부. 한쪽이라도 읽기에 실패한 사진은 양쪽에서 빼고, 그 밖의 칸 목록이 다르면 거부.
 */
public final class RunComparison {

    private static final Set<String> COMPARED = Set.of("B", "C");

    private RunComparison() {}

    public static Comparison compare(RunCells a, RunCells b) {
        if (!a.setName().equals(b.setName()) || a.setVersion() != b.setVersion()) {
            throw new IllegalArgumentException(
                    "평가셋이 다름: " + a.setName() + " v" + a.setVersion() + " / " + b.setName() + " v" + b.setVersion());
        }
        Set<String> excluded = new TreeSet<>(a.failedPhotos());
        excluded.addAll(b.failedPhotos());
        Map<Key, CellOutcome> cellsA = index(a, excluded);
        Map<Key, CellOutcome> cellsB = index(b, excluded);
        if (!cellsA.keySet().equals(cellsB.keySet())) {
            throw new IllegalArgumentException(
                    "칸 목록이 다름(실패 사진을 뺀 뒤): A " + cellsA.size() + "칸, B " + cellsB.size() + "칸");
        }
        int onlyA = 0, onlyB = 0, both = 0, neither = 0, changed = 0, correctedA = 0, correctedB = 0;
        List<CorrectedCell> correctedOnlyB = new ArrayList<>();
        for (Map.Entry<Key, CellOutcome> entry : cellsA.entrySet()) {
            CellOutcome ca = entry.getValue();
            CellOutcome cb = cellsB.get(entry.getKey());
            if (ca.label() != cb.label()
                    || !Objects.equals(ca.answer(), cb.answer())
                    || !Objects.equals(ca.written(), cb.written())) {
                // 버전을 올리지 않고 라벨을 고친 두 실행: 모델 출력이 같아도 A만 맞음·B만 맞음이 생김
                throw new IllegalArgumentException(
                        "같은 평가셋 버전인데 라벨이 다름: " + ca.photo() + " " + ca.no() + "번. 라벨을 고쳤으면 setVersion을 올림");
            }
            CellClass clsA = CellClass.of(ca);
            CellClass clsB = CellClass.of(cb);
            if (clsA.matchesLabel() && clsB.matchesLabel()) {
                both++;
            } else if (clsA.matchesLabel()) {
                onlyA++;
            } else if (clsB.matchesLabel()) {
                onlyB++;
            } else {
                neither++;
            }
            if (ca.result() != cb.result()
                    || !SpellingJudge.normalize(ca.read()).equals(SpellingJudge.normalize(cb.read()))) {
                changed++;
            }
            if (clsA.correctedToAnswer()) {
                correctedA++;
            }
            if (clsB.correctedToAnswer()) {
                correctedB++;
                if (!clsA.correctedToAnswer()) {
                    correctedOnlyB.add(new CorrectedCell(cb.photo(), cb.section(), cb.no(), cb.written(), cb.read()));
                }
            }
        }
        return new Comparison(
                a.label(),
                b.label(),
                onlyA,
                onlyB,
                both,
                neither,
                changed,
                correctedA,
                correctedB,
                correctedOnlyB,
                excluded);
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
