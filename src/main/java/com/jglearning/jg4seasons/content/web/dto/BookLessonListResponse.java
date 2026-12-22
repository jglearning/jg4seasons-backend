package com.jglearning.jg4seasons.content.web.dto;

import com.jglearning.jg4seasons.content.api.LessonSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 권의 회차 목록(번호 순). total = 권의 회차 수 */
public record BookLessonListResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<BookLessonItem> items,

        @Schema(description = "권의 회차 수(= items 길이)", requiredMode = Schema.RequiredMode.REQUIRED)
        int total) {

    public static BookLessonListResponse of(List<LessonSummary> lessons) {
        return new BookLessonListResponse(
                lessons.stream().map(BookLessonItem::of).toList(), lessons.size());
    }

    @Schema(name = "BookLessonItem")
    public record BookLessonItem(
            @Schema(
                    description = "권 안 진도표 순서(1~권의 회차 수, 보충 회차 포함). 반 생성의 startLessonNumber에 그대로 보내는 값",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "7")
            int number,

            @Schema(
                    description = "회차 코드. 화면의 회차 번호·보충 표시는 코드 끝(07, S1)",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "L2-B1-07")
            String code,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Reading Day 7")
            String title,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"regular", "module_review", "integrated", "supplement"})
            String type) {

        static BookLessonItem of(LessonSummary lesson) {
            return new BookLessonItem(lesson.number(), lesson.code(), lesson.title(), lesson.type());
        }
    }
}
