package com.jglearning.jg4seasons.listening.api;

/**
 * 학원 학생들의 하루 청취·완료 집계(일별 사용량, ADR 0041).
 *
 * @param listenedStudents 그날 저장된 구간이 있는 학생 수
 * @param listenedTracks 그날 저장된 구간이 있는 학생·음원 쌍의 수(같은 음원을 반복해도 1)
 * @param completedLessons 처음 완료한 시각이 그날인 학생·회차 쌍의 수
 */
public record ListeningDay(int listenedStudents, int listenedTracks, int completedLessons) {}
