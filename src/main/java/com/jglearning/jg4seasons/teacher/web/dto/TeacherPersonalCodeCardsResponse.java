package com.jglearning.jg4seasons.teacher.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 교사 반 카드 다시 보기(ADR 0054). 그 반 지금 소속 학생, 이름 순. 모양은 관리자 카드 보기와 같다. */
public record TeacherPersonalCodeCardsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TeacherPersonalCodeCardItem> items) {

    @Schema(name = "TeacherPersonalCodeCardItem")
    public record TeacherPersonalCodeCardItem(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    nullable = true,
                    description = "숫자 4자리(0으로 시작 가능). null = 다시 볼 수 없음 — 카드에서 빼고 그 학생만 한 명 재발급",
                    example = "0482")
            @Nullable
            String personalCode) {

        /** 로그에 개인 코드가 남지 않게 */
        @Override
        public String toString() {
            return "TeacherPersonalCodeCardItem[id=" + id + "]";
        }
    }
}
