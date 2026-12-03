package com.jglearning.jg4seasons.academy.api;

import java.time.Instant;

/**
 * 학원과 만든 시각(academy.created_at). 일별 사용량 저장(ADR 0041)이 그 학원의 첫 저장 날짜를 정할 때 쓴다.
 *
 * @param id 학원 id
 * @param createdAt 학원을 만든 시각(UTC)
 */
public record AcademyOpening(long id, Instant createdAt) {}
