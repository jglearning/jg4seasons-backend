package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** 스스로 채점 표시(ADR 0052). 보낸 목록이 그 제출의 표시 전체다(나머지 번호는 맞음) */
public record SelfMarksRequest(
        @ArraySchema(
                arraySchema =
                        @Schema(
                                description =
                                        "틀린 문항 번호. 빈 배열 = 전부 맞음. 순서는 상관없음, 그 제출에 없는 번호·중복은 400 VALIDATION(wrongNos)",
                                example = "[2, 5]",
                                requiredMode = Schema.RequiredMode.REQUIRED))
        @NotNull
        List<@NotNull Integer> wrongNos) {}
