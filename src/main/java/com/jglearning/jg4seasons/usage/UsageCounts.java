package com.jglearning.jg4seasons.usage;

/**
 * 학원 하루 사용량 — usage_daily 한 행의 값.
 *
 * @param enrolledStudents 저장한 시각의 집계 대상 학생 수(활성 학생 중 진행 중인 반에 지금 속한 학생). 전날을 저장할 때만, 더 오래된 날은 null
 * @param listenedStudents 그날 저장된 구간이 있는 학생 수(퇴원·비활성 포함)
 * @param listenedTracks 그날 저장된 구간이 있는 학생·음원 쌍의 수
 * @param completedLessons 처음 완료한 시각이 그날인 학생·회차 쌍의 수
 */
public record UsageCounts(Integer enrolledStudents, int listenedStudents, int listenedTracks, int completedLessons) {}
