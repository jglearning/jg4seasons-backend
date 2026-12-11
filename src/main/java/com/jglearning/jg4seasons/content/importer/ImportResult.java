package com.jglearning.jg4seasons.content.importer;

import java.util.List;

/**
 * 회차 하나를 넣은 결과. reason은 REJECTED일 때만. answerChanges는 학생 표시가 있는 단어시험 문항의 정답 변경("B 3 old → new", ADR 0052) — IMPORTED일
 * 때만 있고, 실행기가 커밋 뒤 WARN으로 남긴다(롤백되면 결과가 돌아오지 않아 남지 않는다)
 */
public record ImportResult(String code, Status status, String reason, List<String> answerChanges) {

    public ImportResult {
        boolean hasReason = reason != null && !reason.isBlank();
        if ((status == Status.REJECTED) != hasReason) {
            throw new IllegalArgumentException("사유는 REJECTED일 때만, 그리고 반드시 있어야 한다: " + status + " " + reason);
        }
        answerChanges = List.copyOf(answerChanges);
        if (!answerChanges.isEmpty() && status != Status.IMPORTED) {
            throw new IllegalArgumentException("정답 변경은 IMPORTED일 때만: " + status);
        }
    }

    public ImportResult(String code, Status status, String reason) {
        this(code, status, reason, List.of());
    }

    public enum Status {
        /** 행을 하나 이상 넣거나 고치거나 지웠다 */
        IMPORTED,
        /** DB가 이미 manifest와 같다 */
        UNCHANGED,
        /** 아무것도 바꾸지 않았다 */
        REJECTED
    }

    static ImportResult rejected(String code, String reason) {
        return new ImportResult(code, Status.REJECTED, reason);
    }
}
