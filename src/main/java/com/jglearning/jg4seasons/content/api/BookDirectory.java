package com.jglearning.jg4seasons.content.api;

import java.util.List;
import java.util.Optional;

/** 다른 모듈이 쓰는 책 조회. */
public interface BookDirectory {

    /** 책은 반의 FK라 반드시 있다 — 없으면 IllegalStateException */
    BookSummary summaryOf(long bookId);

    /**
     * 권 코드(예: L2-B1. 공백은 정리하지 않고, 대소문자는 DB 정렬 규칙대로 구분하지 않음)로 권과 회차 1~권의 회차 수(블랙 28, 그 밖 24)의 id를 진도표 순서로 찾는다. 없는 권이면
     * empty. 회차 번호가 정확히 1~권의 회차 수가 아니면 기준 데이터 오류라
     * IllegalStateException
     */
    Optional<BookLessons> findLessons(String bookCode);

    /**
     * 권 코드로 그 권의 회차 요약 전부를 번호 순으로 찾는다(회차 목록 조회). 없는 권이면 empty. 권 코드 일치와 기준 데이터 오류(IllegalStateException)는 findLessons와
     * 같고, 그에 더해 회차의 묶음·번호가 어긋나도 IllegalStateException(LessonCatalog.lessonsOfBook). 목록의 순서·회차는 findLessons의 lessonIdsByNumber와 같다 — 여기서 고른 number가 반 생성의 시작 회차 번호다
     */
    Optional<List<LessonSummary>> findLessonSummaries(String bookCode);
}
