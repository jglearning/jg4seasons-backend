package com.jglearning.jg4seasons.listening.api;

/**
 * 학원 학생들의 하루 청취·완료 집계(일별 사용량, ADR 0041).
 *
 * @param listenedStudents 그날 저장된 구간이 있는 학생 수
 * @param listenedTracks 그날 저장된 구간이 있는 학생·음원 쌍의 수(같은 음원을 반복해도 1)
 * @param completedLessons 처음 완료한 시각이 그날인 학생·회차 쌍의 수
 */
public record ListeningDay(int listenedStudents, int listenedTracks, int completedLessons) {

    /** 들은 학생은 쌍마다 한 명이라 쌍 수보다 많을 수 없다 */
    public ListeningDay {
        if (listenedStudents < 0 || listenedTracks < 0 || completedLessons < 0) {
            throw new IllegalArgumentException("청취 집계는 0 이상이어야 함");
        }
        if (listenedStudents > listenedTracks) {
            throw new IllegalArgumentException("들은 학생 수가 학생·음원 쌍 수보다 많음");
        }
    }
}
