-- 교사·관리자 × 반 미리보기 학생 역할(ADR 0047, 이슈 #112).
-- 학생 목록·사용량 뷰는 role = 'student'로 걸러 미리보기 학생이 빠진다.
-- ENUM 끝에 값을 더하는 변경은 메타데이터만 바꾼다. 표 복사가 필요해지면 INSTANT 지정으로 바로 실패한다.
ALTER TABLE `user`
    MODIFY role ENUM ('student', 'teacher', 'admin', 'superadmin', 'preview_student') NOT NULL,
    ALGORITHM = INSTANT;
