package com.jglearning.jg4seasons.clazz.api;

import com.jglearning.jg4seasons.content.api.BookLessons;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 새 반. name은 받은 그대로(앞뒤 공백은 만들 때 뺀다), weekdays는 1(월)~7(일). 권과 그 권의 회차(1~회차 수, 블랙 28)는 content.api.BookDirectory.findLessons의
 * 결과 하나로 받는다 — 권 id와 다른 권의 회차가 섞이지 않게. startLessonNumber는 진도표를 시작할 회차 번호(권 안 진도표 순서, 1~회차 수 — 범위는 만들 때 검사, ADR 0058).
 * teacherIds는 담당 교사 최종 값(비어도 됨) — 그 학원 활성 교사·관리자인지는 호출자가 확인한다
 * (사용자는 auth 모듈 소유, ClassTeachers와 같음)
 */
public record NewClass(
        String name,
        BookLessons lessons,
        int startLessonNumber,
        LocalDate startDate,
        List<Integer> weekdays,
        Set<Long> teacherIds) {

    public NewClass {
        teacherIds = Collections.unmodifiableSet(new TreeSet<>(teacherIds));
    }
}
