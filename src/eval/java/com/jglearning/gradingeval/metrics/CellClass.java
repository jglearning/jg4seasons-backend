package com.jglearning.gradingeval.metrics;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.manifest.PrintedHint;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import com.jglearning.jg4seasons.wordtest.grading.SpellingJudge;

/**
 * 칸 분류(이슈 #144 지표 정의).
 *
 * @param automatic 자동 판정(결과가 unclear가 아님)
 * @param matchesLabel 결과가 라벨과 같음(correct↔CORRECT, wrong↔WRONG, blank↔BLANK). illegible은 늘 false
 * @param misjudgment correct·wrong 라벨 칸의 자동 판정이 라벨과 다를 때 READ·JUDGE, 아니면 NONE
 * @param correctedToAnswer wrong 라벨인데 읽은 글자가 정답·허용 답과 같음(틀린 철자를 정답 쪽으로 고쳐 읽음)
 */
public record CellClass(
        boolean automatic, boolean matchesLabel, Misjudgment.Kind misjudgment, boolean correctedToAnswer) {

    public static CellClass of(CellOutcome cell) {
        boolean automatic = cell.result() != AnswerResult.UNCLEAR;
        boolean matches = matches(cell.label(), cell.result());
        Misjudgment.Kind kind = Misjudgment.Kind.NONE;
        boolean judged = cell.label() == Label.CORRECT || cell.label() == Label.WRONG;
        if (automatic && judged && !matches) {
            kind = readAsWritten(cell) ? Misjudgment.Kind.JUDGE : Misjudgment.Kind.READ;
        }
        boolean corrected = cell.label() == Label.WRONG && isAnswer(cell, SpellingJudge.normalize(cell.read()));
        return new CellClass(automatic, matches, kind, corrected);
    }

    private static boolean matches(Label label, AnswerResult result) {
        return switch (label) {
            case CORRECT -> result == AnswerResult.CORRECT;
            case WRONG -> result == AnswerResult.WRONG;
            case BLANK -> result == AnswerResult.BLANK;
            case ILLEGIBLE -> false;
        };
    }

    /** 대소문자·공백 차이는 같다고 봄. 인쇄된 한 글자 문항은 그 글자를 붙여 읽어도 같다고 봄(g + round = ground) */
    private static boolean readAsWritten(CellOutcome cell) {
        String read = SpellingJudge.normalize(cell.read());
        String written = SpellingJudge.normalize(cell.referenceWritten());
        if (read.equals(written)) {
            return true;
        }
        return PrintedHint.letter(cell.section(), cell.hint())
                .map(letter -> read.equals(letter + written))
                .orElse(false);
    }

    private static boolean isAnswer(CellOutcome cell, String read) {
        if (read.isEmpty()) {
            return false;
        }
        if (matchesKey(cell, read)) {
            return true;
        }
        // 운영 SpellingJudge처럼 인쇄된 한 글자를 붙여서도 봄(g + round = ground)
        return PrintedHint.letter(cell.section(), cell.hint())
                .map(letter -> matchesKey(cell, letter + read))
                .orElse(false);
    }

    private static boolean matchesKey(CellOutcome cell, String read) {
        if (SpellingJudge.normalize(cell.answer()).equals(read)) {
            return true;
        }
        return cell.accepted().stream().anyMatch(a -> SpellingJudge.normalize(a).equals(read));
    }
}
