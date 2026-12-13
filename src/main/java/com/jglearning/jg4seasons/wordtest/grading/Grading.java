package com.jglearning.jg4seasons.wordtest.grading;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import java.util.ArrayList;
import java.util.List;

/**
 * 채점 조립: 문항(정답·허용 답·첫 글자)과 읽은 글자를 번호 순으로 짝지어 판정한다 — 뜻 쓰기(A)는 {@link MeaningJudge}, B·C·D는 {@link SpellingJudge}(ADR 0053).
 * 점수 = 맞은 수(unclear·빈칸은 세지 않음). 저장 글자는 GradedAnswer.of가 정한다(빈칸·unclear는 NULL, 허용 답과 다름은 읽은 글자)
 */
public final class Grading {

    private Grading() {}

    /**
     * items와 readings는 같은 길이·같은 번호 순(ReadValidation이 보장). 아니면 IllegalArgumentException
     *
     * @param section 사진의 영역. 인쇄된 첫 글자를 hint에서 꺼내는 방식이 영역마다 다르다
     */
    public static Graded grade(Section section, List<WordTestItem> items, List<Reading> readings) {
        if (items.size() != readings.size()) {
            throw new IllegalArgumentException("문항 " + items.size() + "개와 읽은 " + readings.size() + "개가 다르다");
        }
        List<GradedAnswer> answers = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            WordTestItem item = items.get(i);
            if (item.no() != i + 1) {
                // readings는 번호 1..N 순(ReadValidation) — 문항도 1부터 이어져야 위치로 짝지을 수 있다
                throw new IllegalArgumentException("문항 번호가 1부터 이어지지 않는다: " + (i + 1) + "번 자리에 " + item.no());
            }
            Reading reading = readings.get(i);
            AnswerKey key = new AnswerKey(item.answer(), item.accepted(), item.hint());
            Judgement judgement = section == Section.A
                    ? MeaningJudge.judge(key, reading)
                    : SpellingJudge.judge(section, key, reading);
            answers.add(GradedAnswer.of(item.id(), judgement, reading));
        }
        return new Graded(answers);
    }
}
