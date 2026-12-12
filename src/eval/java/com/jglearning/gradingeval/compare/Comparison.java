package com.jglearning.gradingeval.compare;

import java.util.List;
import java.util.Set;

/**
 * 같은 평가셋 두 실행의 같은 칸 비교(B·C, illegible 제외). "맞음" = 결과가 라벨과 같음.
 *
 * @param changedResult 결과 또는 정규화한 읽은 글자가 다른 칸 수(같은 버전 두 번 실행의 흔들림)
 * @param correctedA A가 정답 쪽으로 고쳐 읽은 칸 수(wrong 라벨)
 * @param correctedB B가 정답 쪽으로 고쳐 읽은 칸 수
 * @param correctedOnlyB B에서만 고쳐 읽은 칸(새 프롬프트가 틀린 철자를 덮는지 확인용)
 * @param excludedPhotos 한쪽이라도 읽기에 실패해 양쪽에서 뺀 사진
 */
public record Comparison(
        RunLabel a,
        RunLabel b,
        int onlyA,
        int onlyB,
        int both,
        int neither,
        int changedResult,
        int correctedA,
        int correctedB,
        List<CorrectedCell> correctedOnlyB,
        Set<String> excludedPhotos) {

    public Comparison {
        correctedOnlyB = List.copyOf(correctedOnlyB);
        excludedPhotos = Set.copyOf(excludedPhotos);
    }
}
