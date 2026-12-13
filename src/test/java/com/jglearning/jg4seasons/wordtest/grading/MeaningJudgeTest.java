package com.jglearning.jg4seasons.wordtest.grading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 뜻 쓰기(A) 판정(ADR 0053): 읽을 수 없음 → 빈칸 → 학생 답 조각이 모두 뜻 목록에 있으면 correct → 그 밖은 unclear + meaning_unmatched. wrong은 내지 않는다. 뜻은 모두
 * 지어낸 것.
 */
class MeaningJudgeTest {

    @ParameterizedTest(name = "[{index}] 정답 {0} / 허용 {1} / 쓴 것 \"{2}\" → {3} {4}")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                // 빈칸·공백만·쉼표만
                "푸른돌;-;'';BLANK;-",
                "푸른돌;-;'   ';BLANK;-",
                "푸른돌;-;-;BLANK;-",
                "푸른돌;-;' , ,';BLANK;-",
                // 뜻 목록 중 하나(정답을 쉼표로 나눈 조각, 전각 쉼표 포함)
                "'푸른돌, 파란돌';-;푸른돌;CORRECT;-",
                "'푸른돌, 파란돌';-;파란돌;CORRECT;-",
                "'푸른돌，파란돌';-;파란돌;CORRECT;-",
                // 허용 답도 쉼표로 나눔
                "푸른돌;'파란 돌, 하늘돌';하늘돌;CORRECT;-",
                // 공백은 전부 지움
                "푸른 돌;-;푸른돌;CORRECT;-",
                "푸른돌;-;'푸 른 돌';CORRECT;-",
                // 끝 조사 하나(학생 답에만)
                "푸른돌;-;푸른돌을;CORRECT;-",
                "푸른돌;-;푸른돌로;CORRECT;-",
                "푸른돌;-;푸른돌의;CORRECT;-",
                // 긴 조사 먼저: 으로를 로보다 먼저 지움
                "푸른돌;-;푸른돌으로;CORRECT;-",
                // 조사만 쓴 답은 지우면 빈 문자열 → 일치 아님
                "푸른돌;-;을;UNCLEAR;MEANING_UNMATCHED",
                // 괄호만 있는 뜻 조각은 괄호를 빼면 빈 뜻 → 조사만 쓴 답과 맞지 않음
                "'푸른돌, (물을)';-;을;UNCLEAR;MEANING_UNMATCHED",
                // 조사는 하나만
                "푸른돌;-;푸른돌을을;UNCLEAR;MEANING_UNMATCHED",
                // 괄호 두 방식(괄호 안 빼기·괄호 기호만 빼기)과 괄호 그대로
                "(물을) 푸르게 하다;-;푸르게 하다;CORRECT;-",
                "(물을) 푸르게 하다;-;물을 푸르게 하다;CORRECT;-",
                "(물을) 푸르게 하다;-;(물을) 푸르게 하다;CORRECT;-",
                "푸른돌(들);-;푸른돌;CORRECT;-",
                // 괄호 안 쉼표는 뜻 구분이 아님: 괄호 속 말만 쓴 답은 맞음이 아니고, 괄호 없이 뜻만 쓴 답은 맞음
                "'(물을, 불을) 푸르게 하다';-;물을;UNCLEAR;MEANING_UNMATCHED",
                "'(물을, 불을) 푸르게 하다';-;푸르게 하다;CORRECT;-",
                "'(물을, 불을) 푸르게 하다';-;'(물을, 불을) 푸르게 하다';CORRECT;-",
                // 짝 안 맞는 괄호(잘린 자료): 괄호를 빼거나 기호만 지운 모양을 만들지 않음
                "'푸른돌, (물을';-;물을;UNCLEAR;MEANING_UNMATCHED",
                "'푸른돌, 물을) 푸르게 하다';-;물을 푸르게 하다;UNCLEAR;MEANING_UNMATCHED",
                "'푸른돌, (물을';-;푸른돌;CORRECT;-",
                // ~ 지움
                "~을 푸르게 하다;-;을 푸르게 하다;CORRECT;-",
                // 조각 둘 다 맞음 / 하나라도 틀림
                "'푸른돌, 파란돌';-;'푸른돌, 파란돌';CORRECT;-",
                "'푸른돌, 파란돌';-;'파란돌，푸른돌';CORRECT;-",
                "'푸른돌, 파란돌';-;'푸른돌, 붉은돌';UNCLEAR;MEANING_UNMATCHED",
                // 빈 조각은 버림
                "푸른돌;-;'푸른돌,,';CORRECT;-",
                // 정답에 없는 말
                "푸른돌;-;붉은돌;UNCLEAR;MEANING_UNMATCHED",
                // 끝 조사 제거로 다른 낱말이 맞음이 되는 장면(알고 받아들임, ADR 0053): 정답 모라에 학생 모라이
                "모라;-;모라이;CORRECT;-",
            })
    void 판정표(String answer, String accepted, String written, AnswerResult result, UnsureReason reason) {
        AnswerKey key =
                new AnswerKey(answer, accepted == null ? List.of() : Arrays.asList(accepted.split("\\|")), null);

        assertThat(MeaningJudge.judge(key, new Reading(written, false))).isEqualTo(new Judgement(result, reason));
    }

    @Test
    void 읽을_수_없음이_글자보다_먼저() {
        AnswerKey key = new AnswerKey("푸른돌", List.of(), null);

        assertThat(MeaningJudge.judge(key, new Reading("푸른돌", true)))
                .isEqualTo(new Judgement(AnswerResult.UNCLEAR, UnsureReason.UNREADABLE));
        assertThat(MeaningJudge.judge(key, new Reading(null, true)))
                .isEqualTo(new Judgement(AnswerResult.UNCLEAR, UnsureReason.UNREADABLE));
    }

    @Test
    void 품사_hint를_학생_답_앞에_붙이지_않는다() {
        // 철자 판정은 한 글자 hint를 붙여 보던 탓에 뒷글자만 쓴 틀린 답이 맞음이 됐다(issues.md 12/11)
        AnswerKey key = new AnswerKey("명모라", List.of(), "명");

        assertThat(MeaningJudge.judge(key, new Reading("모라", false)))
                .isEqualTo(new Judgement(AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED));
        assertThat(MeaningJudge.judge(key, new Reading("명모라", false)))
                .isEqualTo(new Judgement(AnswerResult.CORRECT, null));
    }

    @ParameterizedTest(name = "[{index}] 정답 {0}: 학생 {1} → unclear, 학생 {2} → correct")
    @CsvSource({"모라이,모라,모라이를", "소파이,소파,소파이가", "다로의,다로,다로의를"})
    void 조사_모양으로_끝나는_정답은_끝_글자를_떼지_않는다(String answer, String cut, String withParticle) {
        // 정답 쪽에서도 조사를 지우면 끝 글자가 떨어진 다른 답이 맞음이 된다 → 조사 제거는 학생 답에만
        AnswerKey key = new AnswerKey(answer, List.of(), null);

        assertThat(MeaningJudge.meanings(key)).doesNotContain(cut);
        assertThat(MeaningJudge.judge(key, new Reading(cut, false)))
                .isEqualTo(new Judgement(AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED));
        assertThat(MeaningJudge.judge(key, new Reading(withParticle, false)))
                .isEqualTo(new Judgement(AnswerResult.CORRECT, null));
    }

    @Test
    void 뜻_목록은_정답과_허용_답의_조각을_정규화한_것_빈_뜻은_버림() {
        AnswerKey key = new AnswerKey("푸른 돌, (물을), ~을 푸르게 하다", List.of("파란돌"), null);

        assertThat(MeaningJudge.meanings(key))
                .containsExactlyInAnyOrder("푸른돌", "(물을)", "물을", "을푸르게하다", "파란돌")
                .doesNotContain("");
    }
}
