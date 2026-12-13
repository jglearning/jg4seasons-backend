package com.jglearning.jg4seasons.wordtest.grading;

import com.jglearning.jg4seasons.content.api.WordTestHints;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 철자 판정(B·C·D, 기획 §5-3). LLM은 글자를 옮겨 적기만 하고 맞았는지는 여기서 정한다.
 *
 * <p>순서: 읽을 수 없음 → unclear + unreadable(점수 밖, 2단계에서 학생 확인으로) / 빈칸 → blank / 정규화한 값이 정답·허용 답과 같으면 correct / 인쇄된 첫 글자가
 * 있는 문항(B 한 글자 hint, D {@code x (뜻 · 품사)}의 x — ADR 0053)은 그 글자 뒤에 이어 쓴 나머지만 써도 correct / 그 밖은 wrong. 숙어 자리표시(~·one's·-ing)는
 * 처리하지 않는다(2단계 허용 답).
 */
public final class SpellingJudge {

    /** 공백류 전부(일반·탭·줄바꿈과 유니코드 Z 범주 — NBSP·얇은 공백·전각 공백 등). 읽은 글자에 섞일 수 있다 */
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    /** 폭 없는 공백·BOM. 글자 사이에 끼어도 보이지 않는다 */
    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B\\u200C\\u200D\\u2060\\uFEFF]");
    /** 하이픈·대시·빼기 변형. 손글씨에서는 구분되지 않아 '-'로 통일 */
    private static final Pattern DASHES = Pattern.compile("[\\u2010-\\u2015\\u2212\\uFE58\\uFE63\\uFF0D]");
    /** 작은따옴표 변형(one's). 일반 작은따옴표로 통일 */
    private static final Pattern APOSTROPHES = Pattern.compile("[\\u2018\\u2019\\u02BC\\uFF07]");

    private SpellingJudge() {}

    public static Judgement judge(Section section, AnswerKey key, Reading reading) {
        if (section == Section.A) {
            // A를 철자로 비교하면 허용 답 밖이 wrong이 된다(ADR 0053). A는 MeaningJudge만
            throw new IllegalArgumentException("뜻 쓰기(A)는 철자 판정 대상이 아니다");
        }
        if (reading.unreadable()) {
            return new Judgement(AnswerResult.UNCLEAR, UnsureReason.UNREADABLE);
        }
        String written = normalize(reading.text());
        if (written.isEmpty()) {
            return new Judgement(AnswerResult.BLANK, null);
        }
        if (matches(key, written) || matches(key, continuedAfterPrinted(section, key, written))) {
            return new Judgement(AnswerResult.CORRECT, null);
        }
        return new Judgement(AnswerResult.WRONG, null);
    }

    /** 보이지 않는 글자 제거, 하이픈·작은따옴표 변형 통일, 앞뒤 공백 제거, 소문자, 연속 공백 하나로. null은 빈 문자열 */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String visible = INVISIBLE.matcher(text).replaceAll("");
        String unified =
                APOSTROPHES.matcher(DASHES.matcher(visible).replaceAll("-")).replaceAll("'");
        return SPACES.matcher(unified).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }

    private static boolean matches(AnswerKey key, String written) {
        if (written == null) {
            return false;
        }
        if (normalize(key.answer()).equals(written)) {
            return true;
        }
        return key.accepted().stream().anyMatch(text -> normalize(text).equals(written));
    }

    /**
     * 인쇄된 첫 글자 뒤에 이어 쓴 답으로 보고 그 글자를 붙인 값. 인쇄된 글자가 없는 문항(A 품사·C·B 숙어)은 null. 인쇄된 글자는 영역마다 hint에서 꺼내는 방식이 달라
     * {@link WordTestHints#printedLetter}만 쓴다(ADR 0053)
     */
    private static String continuedAfterPrinted(Section section, AnswerKey key, String written) {
        return WordTestHints.printedLetter(section.dbValue(), key.hint())
                .map(letter -> letter + written)
                .orElse(null);
    }
}
