package com.jglearning.jg4seasons.content.api;

import java.util.List;

/**
 * 권과 그 권의 회차 id. lessonIdsByNumber의 index 0 = 회차 번호 1(권 안 진도표 순서), 크기 = 권의 회차 수. 반 진도표는 시작 회차부터 끝 회차까지라(ADR 0058) 행 수가 이보다
 * 적을 수 있다 — lessonIdsFrom.
 */
public record BookLessons(long bookId, List<Long> lessonIdsByNumber) {

    public BookLessons {
        lessonIdsByNumber = List.copyOf(lessonIdsByNumber);
    }

    /** 권의 회차 수 */
    public int count() {
        return lessonIdsByNumber.size();
    }

    /** 그 번호의 회차가 있는가(1~회차 수) */
    public boolean hasNumber(int number) {
        return number >= 1 && number <= count();
    }

    /** 시작 회차부터 끝 회차까지의 id(진도표 순서). 범위 밖이면 IllegalArgumentException — 호출자가 hasNumber로 먼저 확인한다 */
    public List<Long> lessonIdsFrom(int startNumber) {
        if (!hasNumber(startNumber)) {
            throw new IllegalArgumentException("시작 회차가 1~" + count() + " 밖이다: " + startNumber);
        }
        return lessonIdsByNumber.subList(startNumber - 1, count());
    }
}
