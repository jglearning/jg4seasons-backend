package com.jglearning.jg4seasons.clazz.api;

import com.jglearning.jg4seasons.infra.audit.AuditActor;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 관리자 반 관리(ADM-01·ADM-03). 다른 모듈(admin)이 쓴다. academyId는 인증 주체(JWT)에서 온 값이어야 한다. 다른 학원·없는 반은 404
 * NOT_FOUND.
 */
public interface ClassManagement {

    /** 반 이름 최대 길이(앞뒤 공백 뺀 뒤) */
    int NAME_MAX = 50;

    /** 시작 회차가 범위 밖일 때의 문구(반 만들기·명단 검사가 같은 문구를 쓴다 — ADR 0058) */
    static String startLessonMessage(int lessonCount) {
        return "시작 회차는 1~" + lessonCount + " 사이예요";
    }

    /**
     * 반을 만들고 개강일(포함)부터 수업 요일에 맞는 진도표(class_session, scheduled — 시작 회차부터 권의 끝 회차까지: 시작 회차 1이면 블랙 28, 그 밖 24회. ADR 0058)와 가입 코드를
     * 함께 만든다. 이름이 비었거나 50자 초과면 400 VALIDATION(name), 요일이 잘못되면 400 VALIDATION(weekdays), 시작 회차가 1~권의 회차 수 밖이면 400
     * VALIDATION(startLessonNumber), 그 권이 시작 전·기간 안이 아니면 403 LICENSE_INACTIVE(ADR 0031) — 모두 아무것도
     * 만들지 않는다. 목록 순서는 그 학원 맨 뒤(가장 큰 순서 값 + 1 — ADR 0061). 담당 교사(newClass.teacherIds)도 같은 트랜잭션에서 넣고 감사 CLASS_CREATE 한 건(ADR 0056 — 담당 교사 변경 기록은 따로 남기지 않음).
     * 학원 잠금 안에서 부른다
     */
    ClassDetail create(long academyId, NewClass newClass, AuditActor actor);

    /** 정한 순서(순서 값, 같으면 id — ADR 0061). status가 비면 전부 */
    List<ClassDetail> list(long academyId, Optional<ClassStatus> status);

    ClassDetail find(long academyId, long classId);

    /**
     * 반 행을 잠그고 바꾼다. 빈 칸은 그대로. active가 아니면 그 반 가입 코드로 입장할 수 없다. 끝난 반을 active로 되살리면 등록과 같은 사용권 확인(ADR 0031):
     * 시작 전·기간 안이 아니면 403 LICENSE_INACTIVE, 그 반 학생이 들어와 권 학생 수 한도를 넘으면 409 LICENSE_SEATS_FULL — 둘 다 아무것도 바꾸지 않는다.
     * 상태가 실제로 바뀌면 감사 CLASS_STATUS_CHANGE(ADR 0056). 학원 잠금 안에서 부른다
     */
    ClassDetail change(long academyId, long classId, ClassChange change, AuditActor actor);

    /**
     * 수업 요일을 바꾸고 진도표를 다시 놓는다(ADR 0059). 반 행 잠금 → 진도표 잠금 읽기 → 수업일이 fromDate 이후(그날 포함)인 수업 행을 진도표 순서대로 새 요일에(휴강 행은
     * 그대로, 그 날짜는 건너뜀, seq 다시 매김) → 요일 저장, 한 트랜잭션. 같은 요일을 줘도 같은 규칙으로 다시 놓는다. weekdays는 1(월)~7(일) — 잘못되면 400
     * VALIDATION(weekdays), 그 권이 시작 전·기간 안이 아니면 403 LICENSE_INACTIVE(ADR 0031), fromDate가 개강일 전이면 400
     * VALIDATION(fromDate) — 모두 아무것도 바꾸지 않는다. 요일 값이나 진도표가 실제로 바뀌면 감사 CLASS_WEEKDAYS_CHANGE(from·to·fromDate·role).
     * 반 상태는 보지 않는다(진도표 편집과 같음). 학원 잠금 안에서 부른다
     */
    ClassDetail changeWeekdays(
            long academyId, long classId, List<Integer> weekdays, LocalDate fromDate, AuditActor actor);

    /**
     * 학원 반 목록 순서를 통째로 다시 매긴다(ADR 0061). classIds 순서대로 1부터, classIds에 없는 그 학원 반(상태 무관)은 그 뒤에 지금 순서(순서 값, 같으면
     * id)대로 이어서. 같은 id가 두 번이면 400 VALIDATION(classIds), 그 학원 반이 아닌 id(다른 학원·없는 id)가 하나라도 있으면 404 NOT_FOUND — 둘 다
     * 아무것도 바꾸지 않는다(둘이 함께면 400). 같은 순서를 다시 보내면 바뀌는 행이 없다. 감사 기록 없음. 학원 잠금 안에서 부른다(잠금 뒤 읽은 순서에 번호를 매겨야 동시
     * 저장·반 생성과 섞이지 않는다)
     */
    void reorder(long academyId, List<Long> classIds);

    /** 새 가입 코드와 발급 시각. 이미 입장한 학생의 로그인은 그대로 둔다(옛 코드로 새 입장만 막힘) */
    ClassDetail regenerateAccessCode(long academyId, long classId);
}
