package com.jglearning.jg4seasons.admin.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 5.1 반 목록 순서 변경(ADR 0061). 화면에서 옮긴 결과를 모아 한 번에 보낸다. */
public record ClassOrderRequest(
        @Schema(
                description = "새 순서대로 나열한 반 id. 앞에서부터 1번. 여기 없는 그 학원 반(끝난 반·보관 반 포함)은 이 반들 뒤에 지금 순서대로 이어진다. 1~1000개,"
                        + " 같은 id를 두 번 넣으면 400",
                example = "[12, 7, 9]")
        @NotNull(message = "반을 하나 이상 보내 주세요")
        @Size(min = 1, max = ClassOrderRequest.MAX, message = "반은 1개부터 1000개까지 보낼 수 있어요")
        List<@NotNull Long> classIds) {

    /** 한 번에 보낼 수 있는 반 수 */
    public static final int MAX = 1000;
}
