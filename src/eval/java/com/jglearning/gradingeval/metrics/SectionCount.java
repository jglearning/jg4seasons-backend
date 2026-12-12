package com.jglearning.gradingeval.metrics;

/**
 * 집계에서 뺀 영역(A·D) 건수. 판정 문제 미해결(ADR 0052)이라 지표로 쓰지 않음.
 *
 * @param cells 칸 수(illegible 제외)
 * @param automatic 자동 판정한 칸 수
 * @param mismatches correct·wrong 라벨 칸 중 자동 판정이 라벨과 다른 칸 수
 * @param correctMarkedWrong correct 라벨인데 결과가 WRONG·BLANK인 칸 수(D 이어 쓰기 판정 문제가 여기 나타남)
 */
public record SectionCount(String section, int cells, int automatic, int mismatches, int correctMarkedWrong) {}
