package com.jglearning.gradingeval.compare;

import java.util.List;
import java.util.Set;

/**
 * 같은 설정 여러 번 실행의 흔들림(B·C, illegible 제외, 한 실행에서라도 실패한 사진 제외).
 *
 * @param comparedCells 모든 실행에서 비교한 칸 수
 * @param excludedPhotos 한 실행에서라도 읽기에 실패해 모든 실행에서 뺀 사진
 * @param unstable 결과 또는 정규화한 읽은 글자가 하나라도 다른 칸(1회차 칸 순서)
 * @param firstMisjudged 비교한 칸 중 1회차 오판정 수
 * @param firstMisjudgedUnstable 그중 흔들리는 칸에서 나온 수("두 번 읽어 다르면 unsure"로 걸러지는 몫)
 * @param firstMisjudgedStable 그중 실행마다 같은 칸에서 나온 수
 * @param firstCorrectUnstable 흔들리는 칸 중 1회차에 자동 판정이 라벨과 같았던 수(unsure로 보내면 자동 처리에서 빠지는 몫)
 */
public record Stability(
        int passes,
        int comparedCells,
        Set<String> excludedPhotos,
        List<UnstableCell> unstable,
        int firstMisjudged,
        int firstMisjudgedUnstable,
        int firstMisjudgedStable,
        int firstCorrectUnstable) {

    public Stability {
        // Set.copyOf는 순회 순서가 JVM 실행마다 달라 run.json끼리 비교할 때 차이가 생김
        excludedPhotos = java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(excludedPhotos));
        unstable = List.copyOf(unstable);
        if (passes < 2) {
            throw new IllegalArgumentException("흔들림은 실행이 둘 이상일 때만: " + passes);
        }
        if (comparedCells < 0
                || firstMisjudged < 0
                || firstMisjudgedUnstable < 0
                || firstMisjudgedStable < 0
                || firstCorrectUnstable < 0
                || firstMisjudged > comparedCells) {
            throw new IllegalArgumentException("개수는 0 이상, 1회차 오판정은 비교한 칸 수 이하");
        }
        for (UnstableCell cell : unstable) {
            if (cell.reads().size() != passes) {
                throw new IllegalArgumentException("흔들리는 칸의 실행별 목록이 실행 수와 다름: " + cell.photo() + " " + cell.no() + "번 "
                        + cell.reads().size() + "개, 실행 수 " + passes);
            }
        }
        if (firstMisjudged != firstMisjudgedUnstable + firstMisjudgedStable) {
            throw new IllegalArgumentException("1회차 오판정 수가 나눈 합과 다름");
        }
        if (firstMisjudgedUnstable + firstCorrectUnstable > unstable.size() || unstable.size() > comparedCells) {
            throw new IllegalArgumentException("흔들리는 칸 수가 맞지 않음");
        }
    }
}
