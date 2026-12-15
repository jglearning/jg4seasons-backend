package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 5.2 학생 등록 결과(요청 순서). 카드 인쇄용 개인 코드 평문(다시 보기는 반 카드 보기 — ADR 0054). */
public record StudentCreatedResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PersonalCodeItem> created) {}
