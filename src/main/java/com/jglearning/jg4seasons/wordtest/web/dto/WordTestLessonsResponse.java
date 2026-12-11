package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 단어시험을 볼 수 있는 회차 목록 */
@Schema(name = "WordTestLessons")
public record WordTestLessonsResponse(
        @Schema(
                description = "열린 회차 중 단어시험 문항이 있는 회차, 반 진도표 순서(두 반이면 반 id 순으로 이어 붙이고 같은 회차는 한 번만). 없으면 빈 배열",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<Item> items) {

    @Schema(name = "WordTestLessonItem")
    public record Item(
            @Schema(description = "회차 코드", example = "L2-B1-05", requiredMode = Schema.RequiredMode.REQUIRED)
            String lessonCode,

            @Schema(description = "회차 제목", example = "Reading Day 5", requiredMode = Schema.RequiredMode.REQUIRED)
            String title) {}
}
