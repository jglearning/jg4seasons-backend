package com.jglearning.jg4seasons.clazz;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 반 목록 순서 규칙(ADR 0061). 저장 때 받은 반 id 목록으로 학원 반 전체의 새 순서를 만든다 — 번호(1부터)는 호출자가 이 목록의 자리로 매긴다. DB를 모르는 순수
 * 함수
 */
final class ClassOrder {

    private ClassOrder() {}

    /**
     * 새 순서 = requested 그대로 + current 중 requested에 없는 반(지금 순서대로). current는 그 학원 반 id 전부(지금 순서, 상태 무관). 빠진 반을 뒤에
     * 붙이므로 편집 중 다른 사람이 만든 반이 있어도 저장할 수 있다. 같은 id가 두 번이면 Duplicate, current에 없는 id면 Unknown — 둘 다 있으면
     * Duplicate(형식 오류가 먼저)
     */
    static List<Long> arrange(List<Long> current, List<Long> requested) {
        Set<Long> asked = new HashSet<>(requested);
        if (asked.size() != requested.size()) {
            throw new Duplicate();
        }
        if (!new HashSet<>(current).containsAll(asked)) {
            throw new Unknown();
        }
        List<Long> arranged = new ArrayList<>(requested);
        current.stream().filter(id -> !asked.contains(id)).forEach(arranged::add);
        return List.copyOf(arranged);
    }

    /** 요청에 같은 반이 두 번 */
    static final class Duplicate extends RuntimeException {}

    /** 요청에 그 학원 반이 아닌 id */
    static final class Unknown extends RuntimeException {}
}
