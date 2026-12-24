-- 반 목록 순서(ADR 0061): 목록은 sort_order, id 순. 기존 반은 id(지금 순서 그대로). 새 반은 앱이 학원 최댓값 + 1.
-- 같은 값 금지 제약은 두지 않는다(순서를 통째로 다시 매길 때 중간 충돌, 같은 값이면 id 순).
ALTER TABLE `class`
    ADD COLUMN sort_order INT NOT NULL DEFAULT 0 COMMENT '학원 반 목록 순서(작은 값이 앞, 같으면 id 순)' AFTER status;

-- updated_at은 그대로 둔다(채우기 때문에 배포 시각으로 바뀌지 않게)
UPDATE `class` SET sort_order = id, updated_at = updated_at;
