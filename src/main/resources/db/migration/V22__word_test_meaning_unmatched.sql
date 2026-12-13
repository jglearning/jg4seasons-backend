-- 뜻 쓰기(A)에서 허용 답과 다른 답을 wrong이 아닌 unclear + meaning_unmatched로 저장(ADR 0053, 이슈 #153).
-- 기존 행은 바꾸지 않는다: 새 값을 더하고, meaning_unmatched는 unclear와만 짝짓는다(코드의 Judgement와 같음)
ALTER TABLE word_test_answer DROP CHECK ck_word_test_answer_unsure;

ALTER TABLE word_test_answer
    ADD CONSTRAINT ck_word_test_answer_unsure
        CHECK (unsure_reason IS NULL OR unsure_reason IN ('read_mismatch', 'near_miss', 'unreadable', 'meaning_unmatched')),
    ADD CONSTRAINT ck_word_test_answer_meaning_unmatched
        CHECK (unsure_reason IS NULL OR unsure_reason <> 'meaning_unmatched' OR result = 'unclear');
