package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 5.1 반 생성. 권·개강일·시작 회차는 나중에 바꿀 수 없다(새 반으로). 요일은 수업 요일 변경으로 바꾼다(ADR 0059). */
public record ClassCreateRequest(
        @Schema(description = "앞뒤 공백을 뺀 1~50자. 같은 학원 안에서 겹쳐도 됨") @NotNull @Size(max = 200)
        String name,

        @Schema(description = "권 코드(예: L2-B1). 없는 권이면 400 VALIDATION(bookCode)", example = "L2-B1")
        @NotNull
        @Size(max = 20)
        String bookCode,

        @Schema(description = "개강일(학원 날짜). 지난 날짜도 됨. 이날이 수업 요일이면 1회차") @NotNull
        LocalDate startDate,

        @Schema(
                description = "시작 회차: 권 안 진도표 순서 번호(1~권의 회차 수, 보충 회차 포함). 진도표를 이 회차부터 만든다. 없거나 null이면 1."
                        + " 범위 밖이면 400 VALIDATION(startLessonNumber, 명단 가져오기에서는"
                        + " classes[i].newClass.startLessonNumber). 만든 뒤 바꿀 수 없음",
                example = "1")
        @Nullable
        Integer startLessonNumber,

        @Schema(description = "수업 요일 1(월)~7(일), 하나 이상, 겹침 없음. 아니면 400 VALIDATION(weekdays)", example = "[1, 3]")
        @NotNull
        List<@NotNull Integer> weekdays,

        @Schema(description = "담당 교사 id. 그 학원의 활성 교사·관리자만(아니면 404). 빈 배열 허용") @NotNull
        List<@NotNull Long> teacherIds) {

    /** 시작 회차. 보내지 않았거나 null이면 1(ADR 0058) */
    public int startLessonNumberOrDefault() {
        return startLessonNumber == null ? 1 : startLessonNumber;
    }
}
