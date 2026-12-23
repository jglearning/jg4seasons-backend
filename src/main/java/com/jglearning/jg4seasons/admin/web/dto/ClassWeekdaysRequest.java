package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;

/** 5.1 반 수업 요일 변경(ADR 0059). 두 칸 모두 필수 — 기준 날짜에 기본값이 없다(어느 날부터 바꿀지는 보내는 쪽이 정한다). */
public record ClassWeekdaysRequest(
        @Schema(description = "새 수업 요일 전체. 1(월)~7(일), 1개 이상, 겹치면 400. 지금과 같은 요일을 보내도 된다", example = "[3, 5]")
        @NotNull(message = "수업 요일을 골라 주세요")
        List<@NotNull Integer> weekdays,

        @Schema(
                description = "기준 날짜(학원 달력). 수업일이 이 날짜 이후(그날 포함)인 수업 행을 진도표 순서대로 새 요일에 다시 놓는다 — 첫 행은 이 날짜부터 가장 이른 새 요일."
                        + " 이 날짜 전 행은 그대로. 반 시작일보다 앞이면 400. 요일 값 자체는 이 날짜와 무관하게 바로 바뀐다 — 미래 날짜를 주면 그 전 수업의 뒤로 밀기도 새"
                        + " 요일로 계산된다",
                example = "2026-11-11")
        @NotNull(message = "기준 날짜를 골라 주세요")
        LocalDate fromDate) {}
