package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Report;
import java.util.List;

/**
 * 실행 결과. cells·report·photos는 1회차(대표 지표, --compare 대상).
 *
 * @param extraPasses 2회차부터의 실행 결과(repeat 1이면 빈 목록)
 * @param stability 모든 실행 사이의 흔들림. repeat 1이면 null
 */
public record RunResult(
        RunRecord record,
        List<CellOutcome> cells,
        Report report,
        List<PhotoRow> photos,
        List<PassResult> extraPasses,
        Stability stability) {

    public RunResult {
        cells = List.copyOf(cells);
        photos = List.copyOf(photos);
        extraPasses = List.copyOf(extraPasses);
        if ((stability == null) != extraPasses.isEmpty()) {
            throw new IllegalArgumentException("흔들림은 추가 실행이 있을 때만: 추가 실행 " + extraPasses.size());
        }
    }

    /** 다른 실행과 같은 칸 비교용(1회차) */
    public RunCells runCells() {
        return new RunCells(
                record.setName(),
                record.setVersion(),
                record.modelLabel(),
                record.promptVersion(),
                cells,
                record.failedPhotos().keySet());
    }
}
