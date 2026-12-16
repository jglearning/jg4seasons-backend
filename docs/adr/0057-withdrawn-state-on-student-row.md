# 0057. 퇴원 시각·퇴원시킨 사람을 학생 행에 저장 — 감사 기록은 추적에만 사용

- 상태: 결정 · 날짜: 2026-12-17
- 퇴원생 목록 화면(관리자)을 위한 칸 추가. 학생 퇴원·되살리기 쓰기를 조건부 UPDATE 한 번으로 변경
- 되살리기 감사 `STUDENT_REACTIVATE` 추가

## 배경
- 관리자가 퇴원생을 찾는 방법은 이름 찾기(`POST /admin/students/search`)뿐. 0056으로 교사도 담당 반 학생을 퇴원시킬 수 있게 되어, 관리자가 누가 퇴원됐는지 모르는 경우가 생김
- 요청 화면: 퇴원생 전체를 퇴원 최근 순으로, 퇴원시킨 사람과 함께, 50명씩
- 지금 데이터

| 값 | 지금 |
|---|---|
| 퇴원 여부 | `user.status = inactive` |
| 퇴원 시각 | 칸 없음. `updated_at`은 이름만 바꿔도 갱신됨 |
| 퇴원시킨 사람 | 감사 기록 `STUDENT_DEACTIVATE`의 `actor_id`에만 |

## 선택지
| 안 | 장점 | 단점 |
|---|---|---|
| A. 감사 기록에서 읽기(학생마다 마지막 `STUDENT_DEACTIVATE` 행) | 마이그레이션 없음 | 화면이 추적 기록에 묶여 감사 보관·삭제 정책을 바꿀 수 없음. 마지막 행 고르기·기록 없는 학생·역할 칸 전 행의 대체 값·감사 표 색인·모듈 경계를 넘는 조인이 필요 |
| B. 학생 행에 칸 두기 | 지금 상태를 한 행에서 읽음. 정렬·페이지가 단순 | 마이그레이션과 기존 데이터 채우기 필요 |

## 결정
- B. `user`에 칸 둘

| 항목 | 값 |
|---|---|
| 칸 | `deactivated_at` DATETIME NULL, `deactivated_by` BIGINT NULL |
| FK | `fk_user_deactivated_by` → `user(id)` `ON DELETE SET NULL` |
| CHECK | `ck_user_deactivated_inactive`: `deactivated_at IS NULL OR status = 'inactive'` |
| 채우는 경로 | 학생 퇴원·되살리기만(관리자 학생 변경 API). 직원·미리보기 계정은 NULL |
| 기존 퇴원생 | V25에서 학생마다 마지막 `STUDENT_DEACTIVATE` 감사 행(같은 학원, 가장 큰 id)의 시각으로 채움. 행위자는 `user`에 있을 때만. 감사 행이 없으면 NULL |

- 쓰기: 상태와 칸을 조건부 UPDATE 한 번으로 함께 변경
  - 퇴원 `… WHERE academy_id = ? AND id = ? AND role = 'student' AND status = 'active'`
  - 되살리기 `… SET deactivated_at = NULL, deactivated_by = NULL WHERE … AND status = 'inactive'`
  - 바뀐 행이 1일 때만 감사·로그인 끊기·반 소속 끝내기. 0이면 아무것도 하지 않음(처음 퇴원 시각 유지)
- 퇴원 시각은 초 단위 내림. 같은 요청의 감사 `created_at`과 같은 값
- 되살리기 감사 `STUDENT_REACTIVATE`(detail `role`) 추가. 바뀐 행 1일 때만
- 목록 응답의 퇴원시킨 사람은 `{ id, name }`. 그때 역할은 감사 기록에 있음
- FK 삭제 동작이 감사 `actor_id`·`talk_student_access.changed_by`(기본값, 삭제 막힘)와 다른 이유: 그쪽은 행위자 보존이 필요한 기록, 이 칸은 표시용이라 비워도 됨

## 근거
- 감사 기록은 "무슨 일이 있었나"의 이력, 목록이 필요한 것은 "지금 어떤 상태인가". 수명과 바뀌는 이유가 다름
- 감사 기록은 V25 채우기에서 한 번만 읽음

## 포기한 것
- 퇴원생 목록 정렬용 색인. 학원별 퇴원생 수로는 불필요(`academy_id, role, status` 색인 있음). 느려지면 측정 뒤 추가
- 직원 비활성 이력 칸 채우기

## 배포 순서
- 배포 전 운영 DB에서 퇴원생 수·감사 행 없는 수·행위자 없는 감사 행 수 확인, 배포 뒤 채우기 결과와 대조
- V25 적용 뒤에는 코드 롤백 대신 수정 배포
  - 옛 코드는 되살리기에서 `status`만 바꿔 CHECK 위반(500). 기존 퇴원생도 채우기로 칸이 차 있어 V25 직후부터 해당
  - 배포 중 옛 앱과 새 스키마가 겹치는 시간에도 같은 위험
- 꼭 롤백해야 할 때 먼저 실행(값은 감사 기록으로 다시 채울 수 있음)

```sql
UPDATE `user` SET deactivated_at = NULL, deactivated_by = NULL WHERE deactivated_at IS NOT NULL;
```

## 결과
- 배포 전 확인·채움: (배포 때 기록)

## 알려진 한계
- 잠금 없이 읽은 `User`를 다른 칸 때문에 flush하면(Hibernate 전체 칸 UPDATE) 그사이 커밋된 퇴원·되살리기가 옛 값으로 덮어써질 수 있음. 두 칸이 서로 맞아 CHECK로도 안 걸림. 이 결정 전부터 `status`에 있던 경합(#168)

## 재검토 조건
- 직원 비활성 이력을 화면에 보여 줄 필요가 생기면 직원 경로도 칸 채움
- 퇴원생 목록이 느려지면 측정 뒤 색인 추가
