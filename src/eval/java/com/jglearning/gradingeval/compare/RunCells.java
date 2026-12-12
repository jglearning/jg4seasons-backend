package com.jglearning.gradingeval.compare;

import com.jglearning.gradingeval.metrics.CellOutcome;
import java.util.List;
import java.util.Set;

/**
 * 비교할 실행 하나의 칸 결과.
 *
 * @param model 실행의 모델(사진마다 실제 응답 모델이 다르면 실행기가 정한 대표 표기)
 * @param promptVersion 읽기 프롬프트 버전
 * @param failedPhotos 읽기에 실패한 사진(파일 이름). 이 사진의 칸은 cells에 없음
 */
public record RunCells(
        String setName,
        int setVersion,
        String model,
        String promptVersion,
        List<CellOutcome> cells,
        Set<String> failedPhotos) {

    public RunCells {
        cells = List.copyOf(cells);
        failedPhotos = Set.copyOf(failedPhotos);
    }

    public RunLabel label() {
        return new RunLabel(model, promptVersion);
    }
}
