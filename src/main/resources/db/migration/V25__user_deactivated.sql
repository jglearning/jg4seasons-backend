-- 학생 퇴원 시각·퇴원시킨 사람(ADR 0057, 이슈 #167). 학생 퇴원 경로만 채우고 되살리면 비운다. 직원·미리보기 계정은 NULL
ALTER TABLE `user`
    ADD COLUMN deactivated_at DATETIME NULL COMMENT '학생 퇴원 시각(학생 퇴원 경로만, 되살리면 NULL)',
    ADD COLUMN deactivated_by BIGINT NULL COMMENT '퇴원시킨 사람(표시용)',
    ADD CONSTRAINT fk_user_deactivated_by FOREIGN KEY (deactivated_by) REFERENCES `user` (id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_user_deactivated_inactive CHECK (deactivated_at IS NULL OR status = 'inactive');

-- 기존 퇴원생: 그 학생의 마지막 STUDENT_DEACTIVATE 감사 행(같은 학원, 가장 큰 id). 행위자는 user에 있을 때만. 감사 행이 없으면 NULL.
-- updated_at은 그대로 둔다(채우기 때문에 배포 시각으로 바뀌지 않게)
UPDATE `user` u
    JOIN (SELECT academy_id, target_id, MAX(id) AS id
          FROM audit_log
          WHERE action = 'STUDENT_DEACTIVATE' AND target_type = 'student'
          GROUP BY academy_id, target_id) last
        ON last.academy_id = u.academy_id AND last.target_id = u.id
    JOIN audit_log a ON a.id = last.id
    LEFT JOIN `user` actor ON actor.id = a.actor_id
SET u.deactivated_at = a.created_at,
    u.deactivated_by = actor.id,
    u.updated_at = u.updated_at
WHERE u.role = 'student' AND u.status = 'inactive';
