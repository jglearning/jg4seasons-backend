package com.jglearning.jg4seasons.wordtest.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 철자 판정(기획 §5-3, 11/24 결정): 정규화 → 빈칸 → 정답·허용 답 → 한 글자 hint 뒤에 이어 쓴 답. 읽을 수 없음은 unclear + unreadable(11/25 결정, 점수 밖). 숙어 자리표시(~·one's·-ing)는
 * 처리하지 않는다(2단계).
 */
class SpellingJudgeTest {

    @ParameterizedTest(name = "[{index}] {0} / 허용 {1} / hint {2} / 쓴 것 \"{3}\" 읽기불가 {4} → {5} {6}")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                // 정답·대소문자·앞뒤 공백·한 글자 틀림
                "cheerful;-;-;cheerful;false;CORRECT;-",
                "cheerful;-;-;Cheerful;false;CORRECT;-",
                "cheerful;-;-;'  cheerful  ';false;CORRECT;-",
                "cheerful;-;-;cheerfull;false;WRONG;-",
                // 빈칸
                "cheerful;-;-;'';false;BLANK;-",
                "cheerful;-;-;'   ';false;BLANK;-",
                "cheerful;-;-;-;false;BLANK;-",
                // 읽을 수 없음이 정답 글자·빈칸보다 먼저
                "cheerful;-;-;cheerful;true;UNCLEAR;UNREADABLE",
                "cheerful;-;-;-;true;UNCLEAR;UNREADABLE",
                // 숙어: 띄어쓰기 정규화, 낱말별 hint에는 빼기 규칙 없음
                "jump to;-;j… t…;'jump  to';false;CORRECT;-",
                "jump to;-;j… t…;jumpto;false;WRONG;-",
                "jump to;-;j… t…;to;false;WRONG;-",
                "jump to;-;j… t…;ump to;false;WRONG;-",
                "pass A to B;-;p… A t… B;pass a to b;false;CORRECT;-",
                // 한 글자 hint: 다시 써도, 이어 써도 맞음
                "atmosphere;-;a;atmosphere;false;CORRECT;-",
                "atmosphere;-;a;tmosphere;false;CORRECT;-",
                "atmosphere;-;a;Tmosphere;false;CORRECT;-",
                "atmosphere;-;a;a;false;WRONG;-",
                "atmosphere;-;a;mosphere;false;WRONG;-",
                // 이어 쓰기 규칙은 한 글자 hint에만
                "about;-;ab;out;false;WRONG;-",
                // 허용 답
                "judgment;judgement;-;judgement;false;CORRECT;-",
                "judgment;judgement;-;Judgment;false;CORRECT;-",
                "judgment;judgement|judgemint;-;judgemint;false;CORRECT;-",
                // 다른 공백 문자(NBSP, 전각 공백, 탭)
                "in a box;-;i… a b…;in a　box;false;CORRECT;-",
                "in a box;-;i… a b…;in\ta box;false;CORRECT;-",
                // 얇은 공백·폭 없는 공백, 하이픈·작은따옴표 변형(손글씨에서는 구분되지 않는 글자)
                "in a box;-;-;in a box;false;CORRECT;-",
                "cheerful;-;-;cheer​ful﻿;false;CORRECT;-",
                "second-hand;-;-;second‑hand;false;CORRECT;-",
                "second-hand;-;-;second–hand;false;CORRECT;-",
                "second-hand;-;-;second−hand;false;CORRECT;-",
                "hold one's breath;-;-;hold one’s breath;false;CORRECT;-",
                "second-hand;-;-;secondhand;false;WRONG;-",
                // 한 글자 hint와 허용 답, 대문자 hint
                "rainbow;rain bow;r;ain bow;false;CORRECT;-",
                "atmosphere;-;A;tmosphere;false;CORRECT;-",
                // 숙어 자리표시는 2단계
                "be used to -ing;-;-;be used to;false;WRONG;-",
            })
    void 판정표(
            String answer,
            String accepted,
            String hint,
            String written,
            boolean unreadable,
            AnswerResult result,
            UnsureReason reason) {
        AnswerKey key =
                new AnswerKey(answer, accepted == null ? List.of() : Arrays.asList(accepted.split("\\|")), hint);

        Judgement judgement = SpellingJudge.judge(Section.B, key, new Reading(written, unreadable));

        assertThat(judgement).isEqualTo(new Judgement(result, reason));
    }

    /** 인쇄된 첫 글자는 영역마다 다르다(ADR 0053): B 한 글자, D x (뜻 · 품사)의 x, A 품사·C는 없음 */
    @ParameterizedTest(name = "[{index}] {0} {1} / hint {2} / 쓴 것 \"{3}\" → {4}")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                // D: 인쇄된 x 뒤에 이어 써도, 다시 써도 맞음
                "D;apples;a (사과들 · 명);pples;CORRECT",
                "D;apples;a (사과들 · 명);apples;CORRECT",
                "D;apples;a (사과들 · 명);Pples;CORRECT",
                "D;apples;A (사과들 · 명);pples;CORRECT",
                "D;apples;a (사과들 · 명);pple;WRONG",
                "D;apples;a (사과들 · 명);ples;WRONG",
                // C: hint 없음
                "C;apple;-;pple;WRONG",
                // B 한 글자는 그대로
                "B;apple;a;pple;CORRECT",
            })
    void 영역별_인쇄된_첫_글자(Section section, String answer, String hint, String written, AnswerResult result) {
        Judgement judgement =
                SpellingJudge.judge(section, new AnswerKey(answer, List.of(), hint), new Reading(written, false));

        assertThat(judgement).isEqualTo(new Judgement(result, null));
    }

    @Test
    void 뜻_쓰기는_철자_판정에_넘기면_거부한다() {
        // A를 철자로 비교하면 허용 답 밖이 wrong이 된다(ADR 0053) — A는 MeaningJudge만
        AnswerKey key = new AnswerKey("명모라", List.of(), "명");

        assertThatThrownBy(() -> SpellingJudge.judge(Section.A, key, new Reading("모라", false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 정규화는_앞뒤_공백을_지우고_소문자로_연속_공백을_하나로() {
        assertThat(SpellingJudge.normalize("  Be  Connected\t\tTo ")).isEqualTo("be connected to");
        assertThat(SpellingJudge.normalize(null)).isEmpty();
    }

    @Test
    void 정답이_비면_거부한다() {
        assertThatThrownBy(() -> new AnswerKey(" ", List.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AnswerKey(null, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
    }
}
