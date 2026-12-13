package com.jglearning.jg4seasons.content.api;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 단어시험 hint 모양(ADR 0053). 영역마다 hint의 뜻이 달라 모양 지식을 여기 한 곳에 둔다 — 콘텐츠 import가 {@link #problem}으로 모르는 모양을 거부하고, 판정이
 * {@link #printedLetter}로 인쇄된 첫 글자를 꺼낸다. import가 통과시킨 모양만 판정에 온다.
 *
 * <table>
 *   <caption>영역별 허용 모양</caption>
 *   <tr><th>영역</th><th>허용</th><th>인쇄된 첫 글자</th></tr>
 *   <tr><td>A</td><td>없음 · 품사 한 글자</td><td>없음(품사는 학생 답에 붙지 않음)</td></tr>
 *   <tr><td>B</td><td>없음 · 영문 한 글자(정답 첫 글자) · 숙어 꼴(정답이 여러 낱말)</td><td>한 글자일 때 그 글자. 숙어는 없음(아래 줄에 전체를 씀)</td></tr>
 *   <tr><td>C</td><td>없음</td><td>없음</td></tr>
 *   <tr><td>D</td><td>{@code x (뜻 · 품사)}, x는 정답 첫 글자</td><td>x</td></tr>
 * </table>
 *
 * <p>품사 목록·D 꼴은 {@code scripts/content/build_manifest.py}의 {@code BOOK_POS}·{@code D_HINT}와 같은 값. 첫 글자 비교는 대소문자를 무시한다. 말줄임은
 * {@code …}(U+2026)만. 평가 도구의 첫 글자 해석(라벨 쓴 글자 비교용)은 숙어에도 첫 글자를 돌려줘 {@link #printedLetter}와 다르다(ADR 0053 포기한 것).
 */
public final class WordTestHints {

    /** 품사 한 글자(명사·동사·형용사·부사·전치사·접속사·대명사·감탄사) */
    private static final Set<String> PARTS_OF_SPEECH = Set.of("명", "동", "형", "부", "전", "접", "대", "감");

    private static final Pattern LETTER = Pattern.compile("[A-Za-z]");

    /** D: {@code x (뜻 · 품사)}. 뜻은 공백이 아닌 글자로 시작 */
    private static final Pattern DERIVATIVE =
            Pattern.compile("([A-Za-z]) \\((\\S.*) · (" + String.join("|", PARTS_OF_SPEECH) + ")\\)");

    /** 숙어 꼴의 첫 글자 토큰(낱말 첫 글자 + U+2026) */
    private static final Pattern IDIOM_LETTER = Pattern.compile("[A-Za-z]…");

    /** 숙어 꼴에서 첫 글자 토큰이 아닌 자리표시(내부 문항 전체에서 나온 것 전부, 12/13 조사) */
    private static final Set<String> IDIOM_PLACEHOLDERS = Set.of("a", "A", "B", "one's", "oneself", "-ing", "~ing");

    private WordTestHints() {}

    /**
     * hint가 영역의 허용 모양인지.
     *
     * @param section 영역 {@code A}~{@code D}(DB 값)
     * @param hint 없으면 null
     * @return 허용 모양 밖이면 문구(영역과 hint 포함), 맞으면 empty
     */
    public static Optional<String> problem(String section, String hint, String answer) {
        String shape = switch (section) {
            case "A" -> hint == null || PARTS_OF_SPEECH.contains(hint) ? null : "품사 한 글자";
            case "B" -> spellingHintProblem(hint, answer);
            case "C" -> hint == null ? null : "없음";
            case "D" -> derivativeHintProblem(hint, answer);
            default -> "알려진 영역";
        };
        return Optional.ofNullable(shape).map(expected -> section + " 영역 hint 모양이 " + expected + "이(가) 아니다: " + hint);
    }

    /**
     * 판정이 학생 답 앞에 붙여 볼 인쇄된 첫 글자(소문자). B 영문 한 글자, D {@code x (…)}의 x. A·C·B 숙어·모르는 모양은 empty.
     *
     * @param section 영역 {@code A}~{@code D}(DB 값). 그 밖이면 예외 — 조용히 empty를 주면 이어 쓴 답이 오류 없이 wrong이 된다
     * @param hint 없으면 null
     */
    public static Optional<String> printedLetter(String section, String hint) {
        String letter = switch (section) {
            case "A", "C" -> null;
            case "B" -> hint != null && LETTER.matcher(hint).matches() ? hint : null;
            case "D" -> {
                if (hint == null) {
                    yield null;
                }
                Matcher m = DERIVATIVE.matcher(hint);
                yield m.matches() ? m.group(1) : null;
            }
            default -> throw new IllegalArgumentException("모르는 영역: " + section);
        };
        return Optional.ofNullable(letter).map(s -> s.toLowerCase(Locale.ROOT));
    }

    private static String spellingHintProblem(String hint, String answer) {
        if (hint == null) {
            return null;
        }
        if (LETTER.matcher(hint).matches()) {
            return firstLetterOf(answer, hint) ? null : "정답 첫 글자";
        }
        return answer.strip().contains(" ") && isIdiom(hint) ? null : "영문 한 글자·숙어 꼴";
    }

    /** 공백 하나로 나눈 토큰이 첫 글자 토큰이거나 자리표시, 첫 글자 토큰이 하나 이상 */
    private static boolean isIdiom(String hint) {
        boolean anyLetter = false;
        for (String token : hint.split(" ", -1)) {
            if (IDIOM_LETTER.matcher(token).matches()) {
                anyLetter = true;
            } else if (!IDIOM_PLACEHOLDERS.contains(token)) {
                return false;
            }
        }
        return anyLetter;
    }

    private static String derivativeHintProblem(String hint, String answer) {
        if (hint == null) {
            return "x (뜻 · 품사)";
        }
        Matcher m = DERIVATIVE.matcher(hint);
        if (!m.matches()) {
            return "x (뜻 · 품사)";
        }
        return firstLetterOf(answer, m.group(1)) ? null : "정답 첫 글자로 시작하는 x (뜻 · 품사)";
    }

    private static boolean firstLetterOf(String answer, String letter) {
        return answer.strip().regionMatches(true, 0, letter, 0, 1);
    }
}
