package com.jglearning.gradingeval.metrics;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;

/** 오판정 목록 한 줄(결과 표). correct·wrong 라벨 칸 중 자동 판정이 라벨과 다른 칸 */
public record Misjudgment(
        String photo,
        String section,
        int no,
        String read,
        String written,
        Label label,
        AnswerResult result,
        Kind kind) {

    /** READ = 읽은 글자가 쓴 글자와 다름, JUDGE = 읽은 글자는 같은데 판정이 라벨과 다름 */
    public enum Kind {
        NONE,
        READ,
        JUDGE
    }
}
