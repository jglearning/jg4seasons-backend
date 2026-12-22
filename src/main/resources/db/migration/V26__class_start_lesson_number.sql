-- 반 시작 회차(ADR 0058): 진도표를 이 회차부터 만든다. 기존 반은 1(권의 처음부터).
-- 상한은 권마다 달라(24, 28) 앱에서 검사한다.
ALTER TABLE `class`
    ADD COLUMN start_lesson_number TINYINT NOT NULL DEFAULT 1 COMMENT '진도표 1행의 회차 번호(lesson.number)' AFTER start_date,
    ADD CONSTRAINT ck_class_start_lesson_number CHECK (start_lesson_number >= 1);
