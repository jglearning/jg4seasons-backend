package com.jglearning.jg4seasons.content.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 권의 회차를 시작 회차부터 자르는 규칙(ADR 0058). 번호는 1부터, index = 번호 - 1. */
class BookLessonsTest {

    private final BookLessons lessons = new BookLessons(1, List.of(11L, 12L, 13L, 14L));

    @Test
    void 시작_회차부터_끝까지_준다() {
        assertThat(lessons.lessonIdsFrom(1)).containsExactly(11L, 12L, 13L, 14L);
        assertThat(lessons.lessonIdsFrom(3)).containsExactly(13L, 14L);
        assertThat(lessons.lessonIdsFrom(4)).containsExactly(14L);
    }

    @Test
    void 범위_밖_시작_회차는_거부() {
        assertThatThrownBy(() -> lessons.lessonIdsFrom(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lessons.lessonIdsFrom(5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 번호는_1부터_회차_수까지() {
        assertThat(lessons.count()).isEqualTo(4);
        assertThat(lessons.hasNumber(0)).isFalse();
        assertThat(lessons.hasNumber(1)).isTrue();
        assertThat(lessons.hasNumber(4)).isTrue();
        assertThat(lessons.hasNumber(5)).isFalse();
    }
}
