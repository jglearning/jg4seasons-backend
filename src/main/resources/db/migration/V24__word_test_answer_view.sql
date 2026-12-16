-- 단어시험 정답만 보기 방식(ADR 0055, 이슈 #163): 방식 view, 상태 submitted(채점 없이 끝남)를 더하고 둘을 서로만 짝짓는다.
-- 기존 행은 여섯 상태·self/ai뿐이라 새 CHECK를 모두 통과한다(view·submitted 행 없음).
-- DROP과 ADD를 한 문장에 둔다 — 중간에 실패해도 제약이 빠진 상태가 남지 않게(MySQL 8.4에서 같은 이름 교체 확인)
ALTER TABLE word_test_submission
    DROP CHECK ck_word_test_submission_status,
    DROP CHECK ck_word_test_submission_grading_mode,
    ADD CONSTRAINT ck_word_test_submission_status
        CHECK (status IN ('pending', 'grading', 'confirming', 'graded', 'rejected', 'failed', 'submitted')),
    ADD CONSTRAINT ck_word_test_submission_grading_mode CHECK (grading_mode IN ('self', 'ai', 'view')),
    ADD CONSTRAINT ck_word_test_submission_view_status CHECK (grading_mode <> 'view' OR status = 'submitted'),
    ADD CONSTRAINT ck_word_test_submission_submitted_mode CHECK (status <> 'submitted' OR grading_mode = 'view');
