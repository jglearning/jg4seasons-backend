package com.jglearning.jg4seasons.wordtest.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 채점 조립: 문항(정답·허용 답·첫 글자)과 읽은 글자를 SpellingJudge로 판정, 점수 = 맞은 수. 문항은 지어낸 것 */
class GradingTest {

    static final List<WordTestItem> ITEMS = List.of(
            new WordTestItem(11, 1, "아름다운", "beautiful", null, List.of()),
            new WordTestItem(12, 2, "분위기", "atmosphere", "a", List.of()),
            new WordTestItem(13, 3, "판단", "judgment", null, List.of("judgement")),
            new WordTestItem(14, 4, "받다", "receive", null, List.of()),
            new WordTestItem(15, 5, "도서관", "library", null, List.of()));

    @Test
    void 문항마다_판정하고_점수는_맞은_수() {
        Graded graded = Grading.grade(
                Section.B,
                ITEMS,
                List.of(
                        new Reading("beautful", false), // 틀림
                        new Reading("tmosphere", false), // 첫 글자 뒤에 이어 씀 → 맞음
                        new Reading("Judgement", false), // 허용 답 → 맞음
                        new Reading("", false), // 빈칸
                        new Reading(null, true))); // 읽을 수 없음

        assertThat(graded.score()).isEqualTo(2);
        assertThat(graded.answers())
                .containsExactly(
                        new GradedAnswer(11, "beautful", AnswerResult.WRONG, null),
                        new GradedAnswer(12, "tmosphere", AnswerResult.CORRECT, null),
                        new GradedAnswer(13, "Judgement", AnswerResult.CORRECT, null),
                        new GradedAnswer(14, null, AnswerResult.BLANK, null),
                        new GradedAnswer(15, null, AnswerResult.UNCLEAR, UnsureReason.UNREADABLE));
    }

    @Test
    void 빈칸은_공백만_써도_저장_글자_없이() {
        Graded graded = Grading.grade(Section.B, ITEMS.subList(0, 1), List.of(new Reading("   ", false)));

        assertThat(graded.answers()).containsExactly(new GradedAnswer(11, null, AnswerResult.BLANK, null));
        assertThat(graded.score()).isZero();
    }

    @Test
    void 문항_번호가_1부터_이어지지_않으면_거부한다() {
        List<WordTestItem> skipped = List.of(ITEMS.get(0), ITEMS.get(2));

        assertThatThrownBy(() ->
                        Grading.grade(Section.B, skipped, List.of(new Reading("a", false), new Reading("b", false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("번호");
    }

    @Test
    void 점수는_답안에서_계산한다() {
        Graded graded = new Graded(List.of(
                new GradedAnswer(1, "a", AnswerResult.CORRECT, null),
                new GradedAnswer(2, "b", AnswerResult.WRONG, null),
                new GradedAnswer(3, null, AnswerResult.UNCLEAR, UnsureReason.UNREADABLE)));

        assertThat(graded.score()).isEqualTo(1);
    }

    @Test
    void 저장할_답안은_판정_규칙과_빈칸_글자_규칙을_지킨다() {
        assertThatThrownBy(() -> new GradedAnswer(1, null, AnswerResult.UNCLEAR, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GradedAnswer(1, null, AnswerResult.WRONG, UnsureReason.UNREADABLE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GradedAnswer(1, "abc", AnswerResult.BLANK, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GradedAnswer(1, "abc", AnswerResult.UNCLEAR, UnsureReason.UNREADABLE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new GradedAnswer(1, null, AnswerResult.UNCLEAR, UnsureReason.UNREADABLE).result())
                .isEqualTo(AnswerResult.UNCLEAR);
    }

    @Test
    void 문항과_읽은_수가_다르면_거부한다() {
        assertThatThrownBy(() -> Grading.grade(Section.B, ITEMS, List.of(new Reading("a", false))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 뜻_쓰기는_MeaningJudge로_판정하고_허용_답_밖은_읽은_글자를_남긴다() {
        List<WordTestItem> items = List.of(
                new WordTestItem(31, 1, "blue stone", "푸른돌, 파란돌", "명", List.of()),
                new WordTestItem(32, 2, "red stone", "붉은돌", "명", List.of()),
                new WordTestItem(33, 3, "sky stone", "하늘돌", null, List.of()),
                new WordTestItem(34, 4, "sea stone", "바다돌", null, List.of()));

        Graded graded = Grading.grade(
                Section.A,
                items,
                List.of(
                        new Reading("파란 돌", false), // 뜻 목록 중 하나 → 맞음
                        new Reading("빨간돌", false), // 허용 답 밖 → 확인 필요, 글자 저장
                        new Reading("", false), // 빈칸
                        new Reading(null, true))); // 읽을 수 없음

        assertThat(graded.answers())
                .containsExactly(
                        new GradedAnswer(31, "파란 돌", AnswerResult.CORRECT, null),
                        new GradedAnswer(32, "빨간돌", AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED),
                        new GradedAnswer(33, null, AnswerResult.BLANK, null),
                        new GradedAnswer(34, null, AnswerResult.UNCLEAR, UnsureReason.UNREADABLE));
        assertThat(graded.score()).isEqualTo(1);
    }

    @Test
    void 허용_답과_다름은_unclear와만_짝짓고_읽은_글자가_있어야_한다() {
        for (AnswerResult other : List.of(AnswerResult.CORRECT, AnswerResult.WRONG, AnswerResult.BLANK)) {
            assertThatThrownBy(() -> new Judgement(other, UnsureReason.MEANING_UNMATCHED))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new GradedAnswer(1, null, AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GradedAnswer(1, " ", AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new GradedAnswer(1, "빨간돌", AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED).recognizedText())
                .isEqualTo("빨간돌");
    }

    @Test
    void 저장_글자는_판정에서_정한다_빈칸과_unclear는_없음_허용_답과_다름만_있음() {
        Reading written = new Reading("빨간돌", false);

        assertThat(GradedAnswer.of(1, new Judgement(AnswerResult.CORRECT, null), written)
                        .recognizedText())
                .isEqualTo("빨간돌");
        assertThat(GradedAnswer.of(1, new Judgement(AnswerResult.WRONG, null), written)
                        .recognizedText())
                .isEqualTo("빨간돌");
        assertThat(GradedAnswer.of(1, new Judgement(AnswerResult.BLANK, null), new Reading(" ", false))
                        .recognizedText())
                .isNull();
        assertThat(GradedAnswer.of(
                                1, new Judgement(AnswerResult.UNCLEAR, UnsureReason.UNREADABLE), new Reading("x", true))
                        .recognizedText())
                .isNull();
        assertThat(GradedAnswer.of(1, new Judgement(AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED), written)
                        .recognizedText())
                .isEqualTo("빨간돌");
    }

    @Test
    void 제어_문자만_읽힌_뜻_쓰기_칸은_빈칸이고_채점이_실패하지_않는다() {
        // 판정의 빈칸 기준과 저장 검사의 빈 글자 기준이 다르면 같은 입력에서 늘 예외 → 워커가 같은 사진을 다시 읽는다
        String control = String.valueOf((char) 0x1F);
        List<WordTestItem> items = List.of(new WordTestItem(41, 1, "blue stone", "푸른돌", null, List.of()));

        Graded graded = Grading.grade(Section.A, items, List.of(new Reading(control, false)));

        assertThat(graded.answers()).containsExactly(new GradedAnswer(41, null, AnswerResult.BLANK, null));
    }

    @Test
    void 파생어는_hint의_첫_글자_뒤에_이어_쓴_답도_맞음() {
        List<WordTestItem> items = List.of(new WordTestItem(21, 1, "apple", "apples", "a (사과들 · 명)", List.of()));

        Graded graded = Grading.grade(Section.D, items, List.of(new Reading("pples", false)));

        assertThat(graded.answers()).containsExactly(new GradedAnswer(21, "pples", AnswerResult.CORRECT, null));
        assertThat(graded.score()).isEqualTo(1);
    }
}
