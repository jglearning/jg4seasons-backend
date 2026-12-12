package com.jglearning.gradingeval.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StabilityTest {

    @Test
    void 흔들리는_칸의_실행별_목록_크기가_실행_수와_다르면_거부() {
        UnstableCell twoPasses = new UnstableCell(
                "b1.jpg",
                "B",
                1,
                Label.CORRECT,
                "cake",
                List.of("cake", "cove"),
                List.of(AnswerResult.CORRECT, AnswerResult.WRONG),
                1);

        assertThatThrownBy(() -> new Stability(3, 1, Set.of(), List.of(twoPasses), 0, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("실행 수");
    }

    @Test
    void 뺀_사진은_이름순으로_보관한다() {
        Stability s = new Stability(2, 0, Set.of("b3.jpg", "b1.jpg", "b2.jpg"), List.of(), 0, 0, 0, 0);

        assertThat(s.excludedPhotos()).containsExactly("b1.jpg", "b2.jpg", "b3.jpg");
    }

    @Test
    void 개수가_음수면_거부() {
        assertThatThrownBy(() -> new Stability(2, 3, Set.of(), List.of(), 2, 3, -1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Stability(2, 3, Set.of(), List.of(), 0, 0, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 일회차_오판정이_비교한_칸보다_많으면_거부() {
        assertThatThrownBy(() -> new Stability(2, 1, Set.of(), List.of(), 2, 0, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
