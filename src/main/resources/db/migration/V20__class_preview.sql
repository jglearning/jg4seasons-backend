-- 반 미리보기 소속(ADR 0047, 이슈 #112). 교사·관리자 × 반마다 미리보기 학생 하나.
-- enrollment에 넣지 않는다: enrollment을 읽는 사용권 좌석·관리자 반 학생 수·대시보드에서 조건 없이 빠진다.
-- 처음부터 다시는 student_id를 새 미리보기 학생으로 바꾼다(원본 청취 기록은 지우지 않음).
CREATE TABLE class_preview (
    id          BIGINT   NOT NULL AUTO_INCREMENT,
    academy_id  BIGINT   NOT NULL,
    class_id    BIGINT   NOT NULL,
    owner_id    BIGINT   NOT NULL COMMENT '미리보기를 쓰는 교사·관리자',
    student_id  BIGINT   NOT NULL COMMENT '지금 미리보기 학생(role preview_student)',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_class_preview_owner (class_id, owner_id),
    UNIQUE KEY uk_class_preview_student (student_id),
    KEY ix_class_preview_academy (academy_id),
    CONSTRAINT fk_class_preview_academy FOREIGN KEY (academy_id) REFERENCES academy (id),
    CONSTRAINT fk_class_preview_class FOREIGN KEY (class_id) REFERENCES `class` (id),
    CONSTRAINT fk_class_preview_owner FOREIGN KEY (owner_id) REFERENCES `user` (id),
    CONSTRAINT fk_class_preview_student FOREIGN KEY (student_id) REFERENCES `user` (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
