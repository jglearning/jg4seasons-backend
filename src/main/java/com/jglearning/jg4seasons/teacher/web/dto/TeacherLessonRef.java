package com.jglearning.jg4seasons.teacher.web.dto;

import com.jglearning.jg4seasons.content.api.BookSummary;
import com.jglearning.jg4seasons.content.api.LessonSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/** 회차 짧은 참조(교사 화면 공용 — 반 목록의 오늘 회차, 진도표 행). */
public record TeacherLessonRef(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "L2-B1-05")
        String code,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Reading Day 5")
        String title,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "1",
                description = "교재 묶음 번호(8회차씩 1~3, 블랙 1~4). 회차에 붙은 값이라 진도표 seq와 무관 — 휴강 후 밀기로 행이 밀려도 그대로."
                        + " 학생 회차 목록의 groups[].module과 같은 값")
        int module,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "겨울 1",
                description = "교재 묶음 이름(시즌 이름 + 묶음 번호). 학생 회차 목록의 groups[].label·홈의 today.groupLabel과 같은 값")
        String groupLabel) {

    /** 묶음 이름은 학생 화면과 같은 규칙(BookSummary.moduleLabel). book은 그 회차의 권. 회차 항목은 여기서만 만든다(MatrixLesson.of와 같은 짝) */
    public static TeacherLessonRef of(LessonSummary lesson, BookSummary book) {
        return new TeacherLessonRef(lesson.code(), lesson.title(), lesson.module(), book.moduleLabel(lesson.module()));
    }
}
