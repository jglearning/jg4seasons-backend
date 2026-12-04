-- usage-exporter.sh의 시험 데이터. 시각은 실행한 날의 한국 0시(@f, UTC)를 기준으로 넣어 어느 날 실행해도 같은 값이 나온다.
-- 예상(학원 9001): 재원 3(왼 학생·비활성 학생 제외), 오늘 들은 학생 2·음원 3(어제 1건 제외), 완료 1(어제 1건 제외)
-- 예상(학원 9002): 재원 1, 들은 학생 1·음원 1, 완료 0
-- 일별: 9001은 저장한 날 2026-12-01(한국 0시 = 1796050800), 9002는 저장한 적 없음(만든 날의 전날)
SET FOREIGN_KEY_CHECKS = 0;
SET @f = TIMESTAMP(DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR)) - INTERVAL 9 HOUR;

INSERT INTO academy (id, name, slug) VALUES (9001, 'a', 't-a'), (9002, 'b', 't-b');
INSERT INTO `class` (id, academy_id, book_id, name, start_date, weekdays, access_code, code_issued_at) VALUES
  (9010, 9001, 1, 'A', '2026-11-01', '1010000', 'AAAAAAA1', UTC_TIMESTAMP()),
  (9020, 9002, 1, 'B', '2026-11-01', '1010000', 'AAAAAAA2', UTC_TIMESTAMP());
INSERT INTO `user` (id, academy_id, role, name, status) VALUES
  (9101, 9001, 'student', 's1', 'active'), (9102, 9001, 'student', 's2', 'active'),
  (9103, 9001, 'student', 's3', 'active'), (9104, 9001, 'student', 'left', 'active'),
  (9105, 9001, 'student', 'inactive', 'inactive'), (9201, 9002, 'student', 'o1', 'active');
INSERT INTO enrollment (class_id, student_id, joined_at, left_at) VALUES
  (9010, 9101, '2026-11-01', NULL), (9010, 9102, '2026-11-01', NULL), (9010, 9103, '2026-11-01', NULL),
  (9010, 9104, '2026-11-01', '2026-11-20'), (9010, 9105, '2026-11-01', NULL), (9020, 9201, '2026-11-01', NULL);
INSERT INTO track_progress (student_id, track_id, merged_ranges, last_played_at) VALUES
  (9101, 501, '[]', @f + INTERVAL 1 SECOND), (9101, 502, '[]', @f + INTERVAL 2 SECOND),
  (9102, 501, '[]', @f + INTERVAL 3 SECOND), (9103, 501, '[]', @f - INTERVAL 1 SECOND),
  (9201, 501, '[]', @f + INTERVAL 1 SECOND);
INSERT INTO lesson_progress (student_id, lesson_id, status, completed_at) VALUES
  (9101, 1, 'completed', @f + INTERVAL 5 SECOND), (9102, 1, 'completed', @f - INTERVAL 1 SECOND);
INSERT INTO usage_daily (academy_id, usage_date, enrolled_students, listened_students, listened_tracks, completed_lessons)
  VALUES (9001, '2026-12-01', 3, 0, 0, 0);
SET FOREIGN_KEY_CHECKS = 1;
