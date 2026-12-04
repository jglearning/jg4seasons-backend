package com.jglearning.jg4seasons.usage;

import java.time.LocalDate;
import java.util.Set;

/** usage_daily 읽기·쓰기(구현 usage.persistence.UsageDailyStore) */
public interface DailyRows {

    /** 그 학원의 [from, to] 사이 저장한 날 */
    Set<LocalDate> savedDates(long academyId, LocalDate from, LocalDate to);

    /** 없을 때만 넣는다. 새로 넣었으면 true, 이미 있으면(다른 앱이 먼저 넣은 경우 포함) 값을 바꾸지 않고 false */
    boolean insertIfAbsent(long academyId, LocalDate day, UsageCounts counts);

    /** DB 세션 시간대와 UTC의 차이(초). 0이 아니면 구간·학원의 created_at이 UTC가 아니다 */
    long dbUtcOffsetSeconds();
}
