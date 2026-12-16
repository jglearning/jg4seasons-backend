package com.jglearning.jg4seasons.wordtest;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** ADR 0052 허브 표 + 표에 없는 조합(계획 정해야 할 것 2-a): 방식 × 상태 전 조합 */
class HubStateTest {

    @ParameterizedTest
    @CsvSource({
        "SELF, CONFIRMING, AWAITING_MARK",
        "SELF, GRADED, DONE",
        "AI, PENDING, GRADING",
        "AI, GRADING, GRADING",
        "AI, GRADED, DONE",
        "AI, FAILED, RETAKE",
        "AI, REJECTED, RETAKE",
        "VIEW, SUBMITTED, SUBMITTED",
        // 표에 없는 조합: ERROR 로그 대상, 그 영역만 대체 상태
        "SELF, PENDING, RETAKE",
        "SELF, GRADING, RETAKE",
        "SELF, FAILED, RETAKE",
        "SELF, REJECTED, RETAKE",
        "SELF, SUBMITTED, RETAKE",
        "AI, CONFIRMING, GRADING",
        "AI, SUBMITTED, GRADING",
        "VIEW, PENDING, RETAKE",
        "VIEW, GRADING, RETAKE",
        "VIEW, CONFIRMING, RETAKE",
        "VIEW, GRADED, RETAKE",
        "VIEW, FAILED, RETAKE",
        "VIEW, REJECTED, RETAKE",
    })
    void 최근_제출의_방식과_상태로(WordTestGrading mode, SubmissionStatus status, HubState expected) {
        assertThat(HubState.of(true, mode, status)).isEqualTo(expected);
    }

    @Test
    void 모든_조합이_표에_있다() {
        for (WordTestGrading mode : WordTestGrading.values()) {
            for (SubmissionStatus status : SubmissionStatus.values()) {
                assertThat(HubState.of(true, mode, status)).isNotNull();
            }
        }
    }

    @Test
    void 표에_있는_조합만_정상() {
        Set<SubmissionStatus> self = EnumSet.of(SubmissionStatus.CONFIRMING, SubmissionStatus.GRADED);
        for (SubmissionStatus status : SubmissionStatus.values()) {
            assertThat(HubState.expected(WordTestGrading.SELF, status)).isEqualTo(self.contains(status));
            assertThat(HubState.expected(WordTestGrading.AI, status))
                    .isEqualTo(status != SubmissionStatus.CONFIRMING && status != SubmissionStatus.SUBMITTED);
            assertThat(HubState.expected(WordTestGrading.VIEW, status)).isEqualTo(status == SubmissionStatus.SUBMITTED);
        }
    }

    @Test
    void 제출이_없으면_not_started() {
        assertThat(HubState.of(true, null, null)).isEqualTo(HubState.NOT_STARTED);
    }

    @ParameterizedTest
    @EnumSource(SubmissionStatus.class)
    void 문항이_없으면_제출이_남아_있어도_unavailable(SubmissionStatus status) {
        assertThat(HubState.of(false, WordTestGrading.SELF, status)).isEqualTo(HubState.UNAVAILABLE);
        assertThat(HubState.of(false, WordTestGrading.AI, status)).isEqualTo(HubState.UNAVAILABLE);
        assertThat(HubState.of(false, WordTestGrading.VIEW, status)).isEqualTo(HubState.UNAVAILABLE);
        assertThat(HubState.of(false, null, null)).isEqualTo(HubState.UNAVAILABLE);
    }

    @Test
    void 응답_값은_소문자_밑줄() {
        assertThat(HubState.AWAITING_MARK.value()).isEqualTo("awaiting_mark");
        assertThat(HubState.NOT_STARTED.value()).isEqualTo("not_started");
        assertThat(HubState.SUBMITTED.value()).isEqualTo("submitted");
    }
}
