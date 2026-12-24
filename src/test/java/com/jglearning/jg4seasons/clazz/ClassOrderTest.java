package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 반 목록 순서 규칙(ADR 0061): 보낸 순서 그대로, 빠진 반은 그 뒤에 지금 순서대로. */
class ClassOrderTest {

    @Test
    void 보낸_순서_그대로() {
        assertThat(ClassOrder.arrange(List.of(1L, 2L, 3L), List.of(3L, 1L, 2L))).containsExactly(3L, 1L, 2L);
    }

    @Test
    void 빠진_반은_뒤에_지금_순서대로() {
        assertThat(ClassOrder.arrange(List.of(5L, 2L, 9L, 4L), List.of(9L, 5L))).containsExactly(9L, 5L, 2L, 4L);
    }

    @Test
    void 같은_순서면_그대로() {
        assertThat(ClassOrder.arrange(List.of(1L, 2L, 3L), List.of(1L, 2L, 3L))).containsExactly(1L, 2L, 3L);
    }

    @Test
    void 빈_요청이면_지금_순서() {
        assertThat(ClassOrder.arrange(List.of(4L, 1L), List.of())).containsExactly(4L, 1L);
    }

    @Test
    void 같은_id가_둘이면_거부() {
        assertThatThrownBy(() -> ClassOrder.arrange(List.of(1L, 2L), List.of(1L, 1L)))
                .isInstanceOf(ClassOrder.Duplicate.class);
    }

    @Test
    void 모르는_id면_거부() {
        assertThatThrownBy(() -> ClassOrder.arrange(List.of(1L, 2L), List.of(2L, 7L)))
                .isInstanceOf(ClassOrder.Unknown.class);
    }

    @Test
    void 중복과_모르는_id가_함께면_중복() {
        assertThatThrownBy(() -> ClassOrder.arrange(List.of(1L, 2L), List.of(999L, 1L, 1L)))
                .isInstanceOf(ClassOrder.Duplicate.class);
    }
}
