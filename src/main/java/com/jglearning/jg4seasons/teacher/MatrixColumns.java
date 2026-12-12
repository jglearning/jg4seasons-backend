package com.jglearning.jg4seasons.teacher;

import com.jglearning.jg4seasons.clazz.api.ClassLesson;
import com.jglearning.jg4seasons.clazz.api.SessionStatus;
import com.jglearning.jg4seasons.clazz.api.TeacherClass;
import com.jglearning.jg4seasons.content.api.LessonSummary;
import com.jglearning.jg4seasons.listening.api.LessonBoard;
import java.util.List;
import java.util.Map;

/**
 * 교사 매트릭스(4.2 청취·단어시험)의 회차 열. 두 표가 같은 열을 보도록 한 곳에서 계산한다: 범위(seq, 포함)는 둘 다 오거나 둘 다 null(컨트롤러가 SeqRange로 검증),
 * null이면 오늘 회차가 든 8개 묶음(개강 전 1~8). 휴강 행만 남은 회차는 빼고 seq 순
 */
final class MatrixColumns {

    /** 범위를 빼면 오늘 회차가 든 8개 묶음(결정 C) */
    static final int SEQ_BLOCK = 8;

    /**
     * @param status done(수업 날짜가 오늘 이전 — 진도표 4.5와 같은 기준) 또는 scheduled
     * @param current 오늘 회차인가
     * @param opened 회차가 열렸는가(학생 화면과 같은 규칙)
     */
    record Column(ClassLesson lesson, LessonSummary summary, String status, boolean current, boolean opened) {}

    private MatrixColumns() {}

    static List<Column> of(
            TeacherScope.ScopedClass scoped, Map<Long, LessonSummary> lessons, Integer fromSeq, Integer toSeq) {
        TeacherClass clazz = scoped.clazz();
        LessonBoard.Board classBoard = LessonBoard.evaluate(clazz.lessons(), Map.of(), scoped.today());
        int from;
        int to;
        if (fromSeq != null) {
            from = fromSeq;
            to = toSeq;
        } else {
            int todaySeq = classBoard.today().map(ClassLesson::seq).orElse(1);
            from = (todaySeq - 1) / SEQ_BLOCK * SEQ_BLOCK + 1;
            to = from + SEQ_BLOCK - 1;
        }
        long todayLessonId = classBoard.today().map(ClassLesson::lessonId).orElse(-1L);
        return clazz.lessons().stream()
                .filter(ClassLesson::held)
                .filter(lesson -> lesson.seq() >= from && lesson.seq() <= to)
                .map(lesson -> new Column(
                        lesson,
                        TeacherScope.summaryOf(lessons, clazz, lesson),
                        clazz.doneLessonIds().contains(lesson.lessonId())
                                ? SessionStatus.DONE.value()
                                : SessionStatus.SCHEDULED.value(),
                        lesson.lessonId() == todayLessonId,
                        lesson.open()))
                .toList();
    }
}
