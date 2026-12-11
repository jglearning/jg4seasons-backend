-- 단어시험 스스로 채점(ADR 0052, 이슈 #123)
-- 1) 제출 채점 방식: 기존 행은 AI 흐름이라 ai로 채우고, 기본값 없이 필수로 둔다(값을 빠뜨린 INSERT가 조용히 ai가 되지 않게)
ALTER TABLE word_test_submission
    ADD COLUMN grading_mode VARCHAR(4) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL
        COMMENT 'self = 학생 스스로 채점, ai = AI 채점. 제출 때 학원 설정 복사' AFTER status;

UPDATE word_test_submission SET grading_mode = 'ai';

ALTER TABLE word_test_submission
    MODIFY COLUMN grading_mode VARCHAR(4) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL
        COMMENT 'self = 학생 스스로 채점, ai = AI 채점. 제출 때 학원 설정 복사',
    ADD CONSTRAINT ck_word_test_submission_grading_mode CHECK (grading_mode IN ('self', 'ai')),
    -- self는 confirming(표시 대기)·graded만. ai 쪽은 2단계에서 confirming을 쓸 예정이라 제한하지 않는다
    ADD CONSTRAINT ck_word_test_submission_self_status CHECK (grading_mode <> 'self' OR status IN ('confirming', 'graded'));

-- 2) 칸별 학생 표시: self 제출 때 그 영역 문항 전부로 만들고(wrong NULL = 표시 전) 이후 값만 갱신한다
CREATE TABLE word_test_self_mark (
    id            BIGINT   NOT NULL AUTO_INCREMENT,
    submission_id BIGINT   NOT NULL,
    item_id       BIGINT   NOT NULL,
    wrong         BOOLEAN  NULL COMMENT 'true = 틀림, false = 맞음, NULL = 아직 표시 전',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_word_test_self_mark_submission_item (submission_id, item_id),
    KEY ix_word_test_self_mark_item (item_id),
    CONSTRAINT fk_word_test_self_mark_submission FOREIGN KEY (submission_id) REFERENCES word_test_submission (id),
    CONSTRAINT fk_word_test_self_mark_item FOREIGN KEY (item_id) REFERENCES word_test_item (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 3) 표시 저장 이력: 저장이 실제로 바뀔 때만 한 행 추가, 수정·삭제 없음
CREATE TABLE word_test_self_mark_history (
    id            BIGINT   NOT NULL AUTO_INCREMENT,
    submission_id BIGINT   NOT NULL,
    wrong_nos     JSON     NOT NULL COMMENT '틀린 번호 배열(오름차순)',
    user_id       BIGINT   NOT NULL COMMENT '저장한 사람',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY ix_word_test_self_mark_history_submission (submission_id, id),
    CONSTRAINT fk_word_test_self_mark_history_submission FOREIGN KEY (submission_id) REFERENCES word_test_submission (id),
    CONSTRAINT fk_word_test_self_mark_history_user FOREIGN KEY (user_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
