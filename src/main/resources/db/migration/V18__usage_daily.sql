-- 일별 사용량 표와 집계용 뷰 2개(ADR 0041, 이슈 #100). 머지된 뒤에는 고치지 않는다.
--
-- 날짜는 한국 날짜 고정(학원별 타임존 반영 안 함). 한국 0시 = UTC 15시.
-- 뷰는 수집 전용 계정만 읽는다(앱 코드에서 쓰지 않음 — UsageViewGuardTest). 다른 모듈 표를 조인하는 유일한 예외.
-- SQL SECURITY DEFINER: 뷰를 만든 계정(운영은 Flyway를 돌리는 앱 계정)의 권한으로 표를 읽는다. 수집 계정에는 표 권한이 없다.
--   DEFINER=는 쓰지 않는다(테스트·운영 계정이 달라서). 앱 계정을 지우거나 접속 호스트를 바꾸면 뷰를 다시 만들어야 한다.
-- 읽는 쪽 세션 시간대와 무관하다: 비교하는 칸이 모두 DATETIME이고 기준은 UTC_TIMESTAMP()와 고정 9시간이다.
--   칸을 TIMESTAMP로 바꾸거나 NOW()·UNIX_TIMESTAMP()를 쓰면 수집 세션 시간대에 묶인다.

-- 학원·한국 날짜마다 1행. 앱(usage 모듈)이 매시간 최근 31일 중 빠진 날만 추가하고, 저장한 값은 바꾸지 않는다.
-- enrolled_students는 전날을 저장할 때만(저장한 시각의 인원), 더 오래된 날은 NULL.
-- 나머지 셋은 그날 저장된 listening_segment(created_at)와 처음 완료한 시각(lesson_progress.completed_at)으로 센다.
CREATE TABLE usage_daily (
    academy_id        BIGINT   NOT NULL,
    usage_date        DATE     NOT NULL COMMENT '한국 날짜',
    enrolled_students INT      NULL COMMENT '저장한 시각의 집계 대상 학생 수. 전날 저장 때만',
    listened_students INT      NOT NULL,
    listened_tracks   INT      NOT NULL COMMENT '학생·음원 쌍',
    completed_lessons INT      NOT NULL COMMENT '학생·회차 쌍',
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (academy_id, usage_date),
    CONSTRAINT fk_usage_daily_academy FOREIGN KEY (academy_id) REFERENCES academy (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 활성 학원마다 오늘(한국 날짜) 값. 기록이 없으면 0.
-- enrolled_students: 활성 학생 중, 같은 학원의 진행 중인 반에 지금 속한 학생.
-- 들은 학생·음원, 완료한 회차: 그 학원 학생 전체(퇴원·비활성 포함). 원본 구간은 읽지 않는다(ADR-06).
-- last_played_at은 새 구간이 저장될 때만 바뀐다(중복 재전송·전부 버려진 요청은 그대로).
CREATE SQL SECURITY DEFINER VIEW usage_today AS
WITH period AS (
  SELECT TIMESTAMP(DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR)) - INTERVAL 9 HOUR AS from_utc
), n AS (
  SELECT u.academy_id, COUNT(*) AS students
  FROM `user` u
  WHERE u.role = 'student' AND u.status = 'active'
    AND EXISTS (
      SELECT 1 FROM enrollment e
      JOIN `class` c ON c.id = e.class_id
      WHERE e.student_id = u.id AND e.left_at IS NULL
        AND c.academy_id = u.academy_id AND c.status = 'active')
  GROUP BY u.academy_id
), h AS (
  SELECT u.academy_id, COUNT(DISTINCT tp.student_id) AS students, COUNT(*) AS tracks
  FROM period p
  JOIN `user` u ON u.role = 'student'
  JOIN track_progress tp ON tp.student_id = u.id
   AND tp.last_played_at >= p.from_utc AND tp.last_played_at < p.from_utc + INTERVAL 1 DAY
  GROUP BY u.academy_id
), d AS (
  SELECT u.academy_id, COUNT(*) AS lessons
  FROM period p
  JOIN `user` u ON u.role = 'student'
  JOIN lesson_progress lp ON lp.student_id = u.id
   AND lp.completed_at >= p.from_utc AND lp.completed_at < p.from_utc + INTERVAL 1 DAY
  GROUP BY u.academy_id
)
SELECT a.id AS academy_id,
       COALESCE(n.students, 0) AS enrolled_students,
       COALESCE(h.students, 0) AS listened_students,
       COALESCE(h.tracks, 0)   AS listened_tracks,
       COALESCE(d.lessons, 0)  AS completed_lessons
FROM academy a
LEFT JOIN n ON n.academy_id = a.id
LEFT JOIN h ON h.academy_id = a.id
LEFT JOIN d ON d.academy_id = a.id
WHERE a.status = 'active';

-- 모든 학원(정지 포함)의 마지막 일별 저장 날짜의 한국 0시(Unix 초). 저장한 적이 없으면 학원을 만든 한국 날짜의 전날.
-- 저장이 밀렸는지 알림으로 본다(#107). UNIX_TIMESTAMP()는 세션 시간대를 따라서 쓰지 않는다.
CREATE SQL SECURITY DEFINER VIEW usage_daily_latest AS
SELECT a.id AS academy_id,
       TIMESTAMPDIFF(SECOND, '1970-01-01 00:00:00',
         TIMESTAMP(COALESCE(MAX(ud.usage_date), DATE(a.created_at + INTERVAL 9 HOUR) - INTERVAL 1 DAY))
           - INTERVAL 9 HOUR) AS latest_date_timestamp_seconds
FROM academy a
LEFT JOIN usage_daily ud ON ud.academy_id = a.id
GROUP BY a.id, a.created_at;
