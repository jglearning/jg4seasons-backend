package com.jglearning.jg4seasons.usage;

import java.time.LocalDate;

/** 학원 하루 사용량 세기. 구현은 다른 모듈 api를 모은다(ModuleUsageDayCounter) — 저장 작업 단위 테스트에서 가짜로 바꾸려고 나눔 */
public interface UsageDayCounter {

    /** day = 한국 날짜. withEnrolled면 지금의 집계 대상 학생 수도 센다(전날만) */
    UsageCounts count(long academyId, LocalDate day, boolean withEnrolled);
}
