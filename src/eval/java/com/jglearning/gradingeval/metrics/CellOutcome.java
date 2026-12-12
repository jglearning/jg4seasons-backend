package com.jglearning.gradingeval.metrics;

import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.List;

/**
 * 칸 하나의 실행 결과: 사람 라벨·쓴 글자와 모델이 읽은 글자·판정.
 *
 * @param written 사람이 본 학생 글자. correct 라벨에서 비면 정답과 같다고 봄
 * @param hint 시험지에 인쇄된 hint(인쇄된 글자 문항 판단에 씀)
 * @param read 모델이 읽은 글자. 읽을 수 없음이면 null일 수 있음
 */
public record CellOutcome(
        String photo,
        String section,
        int no,
        Label label,
        String written,
        String answer,
        List<String> accepted,
        String hint,
        String read,
        boolean unreadable,
        AnswerResult result,
        List<String> photoTags) {

    public CellOutcome {
        accepted = List.copyOf(accepted);
        photoTags = List.copyOf(photoTags);
    }

    /** 사람이 본 학생 글자. correct 라벨에서 비어 있으면 정답 */
    public String referenceWritten() {
        if (label == Label.CORRECT && (written == null || written.isBlank())) {
            return answer;
        }
        return written;
    }
}
