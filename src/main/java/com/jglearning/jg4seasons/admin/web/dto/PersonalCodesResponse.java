package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 5.2 재발급 결과. 새 개인 코드 평문(다시 보기는 반 카드 보기 — ADR 0054). */
public record PersonalCodesResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PersonalCodeItem> items) {}
