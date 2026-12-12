package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Report;
import java.util.List;

/**
 * 실행 결과(첫 pass 기준).
 *
 * @param repeat repeat 2일 때 첫 pass와 두 번째 pass 비교. 아니면 null
 */
public record RunResult(
        RunRecord record, List<CellOutcome> cells, Report report, Comparison repeat, List<PhotoRow> photos) {

    public RunResult {
        cells = List.copyOf(cells);
        photos = List.copyOf(photos);
    }

    /** 다른 실행과 같은 칸 비교용 */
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
