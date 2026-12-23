package com.jglearning.jg4seasons.infra.audit;

/** 감사 로그 대상 행위(audit_log.action, 상수 이름 그대로 저장). */
public enum AuditAction {
    /** 개인 코드 재발급 */
    PERSONAL_CODE_REGENERATE,
    /** 반 학생 개인 코드 카드 다시 보기(ADR 0054, 조회 1회에 1건, 대상 = 반, detail에 학생 수 count·via — 번호 없음) */
    PERSONAL_CODE_VIEW,
    /** 반 가입 코드 재발급 */
    CODE_REGENERATE,
    /** 학생 반 이동 */
    STUDENT_MOVE,
    /** 학생 퇴원(비활성화) */
    STUDENT_DEACTIVATE,
    /** 학생 되살리기(ADR 0057, 대상 = 학생, detail에 role). 이번 요청으로 inactive → active가 됐을 때만 */
    STUDENT_REACTIVATE,
    /** 운영자 학원 만들기(첫 관리자 포함, SYS-07) */
    ACADEMY_CREATE,
    /** 운영자 교재 사용권 지정·변경(SYS-07, detail에 전·후 값) */
    LICENSE_SET,
    /** 학원관리자 명단 가져오기(ADR 0036, 대상 = 학원, detail에 반 id·학생 수 — 이름·개인 코드 없음) */
    ROSTER_IMPORT,
    /** 운영자 학생별 프리토킹 켜기·끄기(ADR 0040, 대상 = 학원, detail에 학생 수·enabled — 학생 id·이름 없음) */
    TALK_ACCESS_SET,
    /** 교사·관리자가 반 화면에서 미리보기 학생으로 들어가기(ADR 0047, 대상 = 반, detail 없음) */
    PREVIEW_ENTER,
    /** 미리보기 학생 처음부터 다시(새 미리보기 학생으로 교체 후 들어가기, 대상 = 반, detail 없음) */
    PREVIEW_RESET,
    /** 운영자 학원 단어시험 설정 바꾸기(#142, 대상 = 학원, detail에 전·후 enabled·grading·classIds — 학원 전체는 classIds null) */
    WORD_TEST_SETTINGS_SET,
    /** 반 만들기(ADR 0056, 대상 = 반, detail에 담당 교사 teacherIds — 자동 포함 뒤 최종 값, 오름차순 — 와 role). 반 관리·명단 가져오기 모두 */
    CLASS_CREATE,
    /** 반 담당 교사 변경(ADR 0056, 대상 = 반, detail에 교사 id added·removed 오름차순과 role). 바뀐 반마다 한 건, 바뀐 것이 없으면 기록 안 함 */
    CLASS_TEACHERS_CHANGE,
    /** 반 상태 변경(ADR 0056, 대상 = 반, detail에 from·to(active·finished·archived)와 role). 같은 값이면 기록 안 함 */
    CLASS_STATUS_CHANGE,
    /**
     * 반 수업 요일 변경(ADR 0059, 대상 = 반, detail에 from·to(요일 숫자 1(월)~7(일) 오름차순)·fromDate(기준 날짜 YYYY-MM-DD)·moved(날짜가 달라진 진도표 행 수, 0이면
     * 요일 값만 바뀜)·role). 요일 값도 진도표도 그대로면 기록 안 함
     */
    CLASS_WEEKDAYS_CHANGE
}
