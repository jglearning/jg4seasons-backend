package com.jglearning.jg4seasons.usage;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 일별 사용량을 저장할 날 고르기(ADR 0041). 순수 함수 */
final class UsageDays {

    /** 늦게 저장할 수 있는 최대 일 수. 이보다 오래 빠진 날은 저장하지 않는다(원본 구간은 남아 있어 따로 채울 수 있음) */
    static final int WINDOW_DAYS = 31;

    private UsageDays() {}

    /** 창의 첫날(오늘 − 31일). 저장할 날 고르기와 저장한 날 조회가 같은 값을 써야 첫날을 매번 다시 계산하지 않는다 */
    static LocalDate windowStart(LocalDate today) {
        return today.minusDays(WINDOW_DAYS);
    }

    /**
     * [max(today − 31일, createdOn), today − 1] 중 saved에 없는 날, 오름차순. 오늘은 아직 끝나지 않아 넣지 않는다. createdOn이 오늘 이후면 빈 목록
     *
     * @param today 한국 날짜 오늘
     * @param createdOn 학원을 만든 한국 날짜
     * @param saved 이미 저장한 날(창 밖 날짜가 섞여도 된다)
     */
    static List<LocalDate> toSave(LocalDate today, LocalDate createdOn, Set<LocalDate> saved) {
        LocalDate windowStart = windowStart(today);
        LocalDate from = createdOn.isAfter(windowStart) ? createdOn : windowStart;
        return from.datesUntil(today.isAfter(from) ? today : from)
                .filter(day -> !saved.contains(day))
                .toList();
    }
}
