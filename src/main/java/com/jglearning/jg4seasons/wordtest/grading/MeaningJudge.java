package com.jglearning.jg4seasons.wordtest.grading;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 뜻 쓰기(A) 판정(ADR 0053). 글자 비교로는 같은 뜻 다른 표현을 가리지 못하므로 허용 답 밖은 틀림이 아니라 판정 못 함(unclear)으로 넘겨 교사가 본다. wrong은 내지 않는다.
 *
 * <p>순서: 읽을 수 없음 → unclear + unreadable / 정규화 뒤 빈칸 → blank / 학생 답을 쉼표로 나눈 조각이 모두 뜻 목록에 있으면 correct / 그 밖은 unclear +
 * meaning_unmatched. 품사 hint는 쓰지 않는다.
 *
 * <p>정규화는 일치를 늘리는 방향만 있다. 그래서 늘어난 일치가 틀린 답을 맞음으로 만들지 않게 두 곳을 막는다: 끝 조사 제거는 학생 답에만(정답 쪽에서 하면 조사 모양으로 끝나는
 * 뜻의 끝 글자가 떨어진다), 정규화 뒤 빈 문자열은 어느 쪽에서도 일치로 치지 않는다.
 */
public final class MeaningJudge {

    /** 뜻 구분(쉼표, 전각 쉼표) */
    private static final Pattern SEPARATOR = Pattern.compile("[,，]");
    /**
     * 공백류 전부(유니코드 Z 범주 포함)와 제어 문자 — 띄어쓰기는 뜻을 가르지 않는다. 제어 문자까지 지워야 빈칸 판단이 저장 검사(GradedAnswer의 isBlank)와 같아진다
     */
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\p{Cc}]+");
    /** 폭 없는 공백·BOM */
    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B\\u200C\\u200D\\u2060\\uFEFF]");
    /** 괄호와 그 안 */
    private static final Pattern PAREN_GROUP = Pattern.compile("\\([^)]*\\)");

    /** 끝 조사(닫힌 목록). 긴 것 먼저 — 으로를 로보다 먼저 */
    private static final List<String> PARTICLES =
            List.of("으로", "을", "를", "이", "가", "은", "는", "의", "에", "로", "와", "과", "도");

    private MeaningJudge() {}

    public static Judgement judge(AnswerKey key, Reading reading) {
        if (reading.unreadable()) {
            return new Judgement(AnswerResult.UNCLEAR, UnsureReason.UNREADABLE);
        }
        List<String> pieces = studentPieces(reading.text());
        if (pieces.isEmpty()) {
            return new Judgement(AnswerResult.BLANK, null);
        }
        Set<String> meanings = meanings(key);
        if (pieces.stream().allMatch(piece -> matches(meanings, piece))) {
            return new Judgement(AnswerResult.CORRECT, null);
        }
        return new Judgement(AnswerResult.UNCLEAR, UnsureReason.MEANING_UNMATCHED);
    }

    /**
     * 정답과 허용 답을 괄호 밖 쉼표로 나눈 조각마다 세 모양(괄호 그대로·괄호와 그 안 빼기·괄호 기호만 빼기)을 정규화한 뜻 목록. 괄호 짝이 맞지 않는 조각(잘린 자료)은 그대로만
     * 넣는다 — 괄호를 풀면 괄호 속 말이 혼자 뜻이 되어 그 말만 쓴 답이 맞음이 된다. 빈 뜻은 버린다. 조사는 지우지 않는다
     */
    public static Set<String> meanings(AnswerKey key) {
        Set<String> out = new LinkedHashSet<>();
        List<String> texts = new ArrayList<>();
        texts.add(key.answer());
        texts.addAll(key.accepted());
        for (String text : texts) {
            for (String piece : splitOutsideParens(text)) {
                addIfNotEmpty(out, compact(piece));
                if (balanced(piece)) {
                    addIfNotEmpty(out, compact(PAREN_GROUP.matcher(piece).replaceAll("")));
                    addIfNotEmpty(out, compact(piece.replace("(", "").replace(")", "")));
                }
            }
        }
        return out;
    }

    /** 학생 답을 괄호 밖 쉼표로 나눠 정규화한 조각. 빈 조각은 버린다 */
    private static List<String> studentPieces(String text) {
        if (text == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String piece : splitOutsideParens(text)) {
            String compacted = compact(piece);
            if (!compacted.isEmpty()) {
                out.add(compacted);
            }
        }
        return out;
    }

    /** 그대로 비교가 실패하면 끝 조사 하나를 지우고 한 번 더. 지운 뒤 빈 문자열이면 일치 아님 */
    private static boolean matches(Set<String> meanings, String piece) {
        if (meanings.contains(piece)) {
            return true;
        }
        for (String particle : PARTICLES) {
            if (piece.endsWith(particle)) {
                String stem = piece.substring(0, piece.length() - particle.length());
                return !stem.isEmpty() && meanings.contains(stem);
            }
        }
        return false;
    }

    /** 괄호 깊이가 0인 쉼표에서만 나눈다(괄호 안 쉼표는 뜻 구분이 아니다). 짝 없는 닫는 괄호는 깊이를 0 밑으로 내리지 않는다 */
    private static List<String> splitOutsideParens(String text) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (depth == 0 && SEPARATOR.matcher(String.valueOf(c)).matches()) {
                out.add(text.substring(start, i));
                start = i + 1;
            }
        }
        out.add(text.substring(start));
        return out;
    }

    /** 여는 괄호마다 뒤에 닫는 괄호가 있고, 앞에 여는 괄호 없는 닫는 괄호가 없음 */
    private static boolean balanced(String piece) {
        int depth = 0;
        for (int i = 0; i < piece.length(); i++) {
            char c = piece.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }

    /** 보이지 않는 글자·공백·물결표 제거, 소문자 */
    private static String compact(String text) {
        String visible = INVISIBLE.matcher(text).replaceAll("");
        return SPACES.matcher(visible).replaceAll("").replace("~", "").toLowerCase(Locale.ROOT);
    }

    private static void addIfNotEmpty(Set<String> out, String meaning) {
        if (!meaning.isEmpty()) {
            out.add(meaning);
        }
    }
}
