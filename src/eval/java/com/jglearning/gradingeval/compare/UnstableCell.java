package com.jglearning.gradingeval.compare;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.List;

/**
 * 실행 사이에 결과 또는 읽은 글자가 달라진 칸 하나.
 *
 * @param written 기준 글자({@code CellOutcome.referenceWritten()})
 * @param reads 실행 순서대로 읽은 글자(unreadable이면 null일 수 있음)
 * @param results 실행 순서대로 판정 결과
 * @param misjudgedPasses 오판정(자동 판정이 라벨과 다름)이 나온 실행 수
 */
public record UnstableCell(
        String photo,
        String section,
        int no,
        Label label,
        String written,
        List<String> reads,
        List<AnswerResult> results,
        int misjudgedPasses) {

    public UnstableCell {
        reads = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(reads));
        results = List.copyOf(results);
        if (reads.size() != results.size() || misjudgedPasses < 0 || misjudgedPasses > results.size()) {
            throw new IllegalArgumentException("실행 수가 맞지 않음: " + photo + " " + no + "번");
        }
    }
}
