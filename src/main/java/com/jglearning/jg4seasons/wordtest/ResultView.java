package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;

/** 응답의 문항 값. 결과는 DB 판정 그대로(correct·wrong·blank·unclear) */
final class ResultView {

    private ResultView() {}

    /** 읽은 글자, 없으면 "" */
    static String written(String recognized) {
        return recognized == null ? "" : recognized;
    }

    /** 스스로 채점 칸의 결과: 학생이 틀렸다고 표시했으면 wrong, 아니면 correct(blank·unclear는 없음) */
    static String self(boolean wrong) {
        return (wrong ? AnswerResult.WRONG : AnswerResult.CORRECT).dbValue();
    }
}
