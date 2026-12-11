package com.jglearning.jg4seasons.wordtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 스스로 채점 제출의 방식·상태 검사(ADR 0052). DB CHECK가 self 제출의 상태를 confirming·graded로 막으므로 그 밖의 상태는 통합 테스트로 만들 수 없어 단위로 본다
 */
class SelfMarkGuardTest {

    @Test
    void self_제출의_confirming과_graded는_통과() {
        assertThat(SelfMarkService.requireSelf(row(WordTestGrading.SELF, SubmissionStatus.CONFIRMING)))
                .isNotNull();
        assertThat(SelfMarkService.requireSelf(row(WordTestGrading.SELF, SubmissionStatus.GRADED)))
                .isNotNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = SubmissionStatus.class,
            names = {"PENDING", "GRADING", "FAILED", "REJECTED"})
    void self_제출의_그_밖_상태는_버그로_보고_IllegalStateException(SubmissionStatus status) {
        assertThatThrownBy(() -> SelfMarkService.requireSelf(row(WordTestGrading.SELF, status)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("제출 7");
    }

    @Test
    void ai_제출은_상태와_상관없이_409() {
        assertThatThrownBy(() -> SelfMarkService.requireSelf(row(WordTestGrading.AI, SubmissionStatus.GRADED)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("NOT_SELF_GRADING");
    }

    private static SubmissionRow row(WordTestGrading mode, SubmissionStatus status) {
        return new SubmissionRow(7, "c", 1, 1, Section.B, 1, status, null, 3, Instant.EPOCH, null, mode);
    }
}
