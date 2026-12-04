package com.jglearning.jg4seasons.listening.api;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import java.time.Instant;

/**
 * 일별 사용량 저장(usage 모듈)이 쓰는 하루 집계. 청취 집계 표에는 학원 칸이 없어 학생 범위는 auth가 확인한 묶음으로만 받는다.
 */
public interface ListeningUsage {

    /**
     * [from, to) 사이에 DB에 저장된 구간(listening_segment.created_at)과 처음 완료한 시각(lesson_progress.completed_at)으로 센다. 원본 구간은 읽기만
     * 한다(ADR-06). 빈 묶음이면 쿼리 없이 0
     *
     * @throws IllegalArgumentException from이 to보다 앞이 아니면(같아도 거부)
     */
    ListeningDay dayOf(AcademyStudents students, Instant from, Instant to);
}
