package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 매트릭스 seq 범위(순수 함수). 컨트롤러 검사(SeqRange)를 거치지 않은 호출도 500 NPE 대신 이유가 있는 예외로(#140 리뷰 5) */
class MatrixColumnsTest {

    @Test
    void 범위를_주면_그대로() {
        assertThat(MatrixColumns.span(2, 5, 10)).isEqualTo(new MatrixColumns.Span(2, 5));
        assertThat(MatrixColumns.span(3, 3, 10)).isEqualTo(new MatrixColumns.Span(3, 3));
    }

    @Test
    void 범위가_없으면_오늘_회차가_든_8개_묶음() {
        assertThat(MatrixColumns.span(null, null, 1)).isEqualTo(new MatrixColumns.Span(1, 8));
        assertThat(MatrixColumns.span(null, null, 8)).isEqualTo(new MatrixColumns.Span(1, 8));
        assertThat(MatrixColumns.span(null, null, 9)).isEqualTo(new MatrixColumns.Span(9, 16));
        assertThat(MatrixColumns.span(null, null, 17)).isEqualTo(new MatrixColumns.Span(17, 24));
    }

    @Test
    void 짝이_없거나_순서가_뒤집히면_예외() {
        assertThatThrownBy(() -> MatrixColumns.span(3, null, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MatrixColumns.span(null, 3, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MatrixColumns.span(5, 2, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
