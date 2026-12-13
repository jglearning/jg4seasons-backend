package com.jglearning.jg4seasons.wordtest.grading;

/**
 * 한 문항의 채점 결과(저장할 모양).
 *
 * @param recognizedText 읽은 글자. 빈칸·unclear(허용 답과 다름 제외)면 null
 * @param unsureReason 애매한 이유, 없으면 null
 */
public record GradedAnswer(long itemId, String recognizedText, AnswerResult result, UnsureReason unsureReason) {

    /**
     * 판정 규칙은 Judgement와 같다(unclear는 이유 필수, unreadable·meaning_unmatched는 unclear와만). 글자: 빈칸·unclear는 없음, 단 허용 답과 다름
     * (meaning_unmatched)은 교사가 학생이 쓴 글자를 보고 판단하므로 필수(ADR 0053)
     */
    public GradedAnswer {
        new Judgement(result, unsureReason);
        if (unsureReason == UnsureReason.MEANING_UNMATCHED) {
            if (recognizedText == null || recognizedText.isBlank()) {
                throw new IllegalArgumentException("허용 답과 다름에는 읽은 글자가 있어야 한다");
            }
        } else if ((result == AnswerResult.BLANK || result == AnswerResult.UNCLEAR) && recognizedText != null) {
            throw new IllegalArgumentException(result + "에는 읽은 글자를 두지 않는다");
        }
    }
}
