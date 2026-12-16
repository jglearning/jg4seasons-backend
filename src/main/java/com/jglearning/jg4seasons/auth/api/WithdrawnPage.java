package com.jglearning.jg4seasons.auth.api;

import java.util.List;

/** 퇴원생 목록 한 쪽. total = 그 학원 퇴원생 전체 수 */
public record WithdrawnPage(long total, List<WithdrawnStudent> items) {

    public WithdrawnPage {
        items = List.copyOf(items);
    }
}
