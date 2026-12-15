package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 5.2 반 카드 다시 보기(ADR 0054). 그 반 지금 소속 학생, 이름 순. */
public record PersonalCodeCardsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PersonalCodeCardItem> items) {}
