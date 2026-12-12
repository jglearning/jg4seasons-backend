package com.jglearning.gradingeval.compare;

/**
 * B 실행에서만 틀린 철자를 정답 쪽으로 고쳐 읽은 칸.
 *
 * @param written 사람이 본 학생 글자(wrong 라벨)
 * @param readB B 실행이 읽은 글자
 */
public record CorrectedCell(String photo, String section, int no, String written, String readB) {}
