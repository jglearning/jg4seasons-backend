package com.jglearning.jg4seasons.wordtest.grading;

import java.util.List;

/**
 * 한 문항의 비교 대상. A·B·C·D 모두 문항 표의 정답·허용 답·hint로 만든다. A의 뜻 목록(조각·괄호 모양)은 MeaningJudge가 판정 안에서 만든다.
 *
 * @param hint 문항 표의 hint 그대로(A 품사, B 인쇄된 첫 글자, D 첫 글자와 뜻·품사). 판정은 영역별 인쇄된 첫 글자(WordTestHints.printedLetter — B 한 글자, D
 *     x (…)의 x)만 학생 답 앞에 붙여 본다. A의 품사는 판정에 쓰이지 않는다. 없으면 null
 */
public record AnswerKey(String answer, List<String> accepted, String hint) {

    public AnswerKey {
        if (answer == null || answer.isBlank()) {
            throw new IllegalArgumentException("정답이 비었다");
        }
        accepted = accepted == null ? List.of() : List.copyOf(accepted);
    }
}
