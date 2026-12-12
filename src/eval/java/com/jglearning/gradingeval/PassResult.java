package com.jglearning.gradingeval;

import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Report;
import java.util.List;

/**
 * 2회차부터 한 실행의 칸 결과·지표·사진별 결과. 대표 지표(1회차)와 합치지 않고 실행별 값·범위로만 씀.
 *
 * @param pass 실행 번호(2부터)
 */
public record PassResult(int pass, List<CellOutcome> cells, Report report, List<PhotoRow> photos) {

    public PassResult {
        if (pass < 2) {
            throw new IllegalArgumentException("추가 실행 번호는 2부터: " + pass);
        }
        cells = List.copyOf(cells);
        photos = List.copyOf(photos);
    }
}
