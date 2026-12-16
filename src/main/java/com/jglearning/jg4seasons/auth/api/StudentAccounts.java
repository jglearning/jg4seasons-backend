package com.jglearning.jg4seasons.auth.api;

import java.util.Collection;
import java.util.List;

/**
 * 학생 계정과 개인 코드(ADM-02·AUTH-05·ADM-06, ADR-22). 다른 모듈(admin·teacher)이 쓴다. academyId는 인증 주체(JWT)에서 온 값이어야 한다.
 *
 * <p>개인 코드는 숫자 4자리, 학원 안 고유, DB에는 HMAC(로그인 확인)과 AES-GCM 암호문(다시 보기)만 — 평문은 발급·재발급의 IssuedCode와 반 카드 다시
 * 보기의 PersonalCodeCard로만 돌려준다(ADR 0054). 다른 학원 학생·교사 id·없는 id는 404
 * NOT_FOUND(아무것도 바꾸지 않음). 이름은 앞뒤 공백을 지운 뒤 1~30자(아니면 400 VALIDATION name). 반 소속(enrollment)은 다루지 않는다(clazz).
 * 같은 학원의 코드 발급이 겹치지 않게 호출자는 학원 잠금(academy.api.AcademyDirectory.lockForAdminWrite)을 먼저 잡는다.
 */
public interface StudentAccounts {

    /** 이름 검색 결과 최대 수(결정 E) */
    int SEARCH_LIMIT = 50;

    /** 학생을 만들고 개인 코드를 발급한다. 요청 순서대로 */
    List<IssuedCode> create(long academyId, List<NewStudent> students);

    /**
     * 새 개인 코드(studentIds 순서대로, 같은 id는 첫 순서로 한 번). 옛 코드는 바로 무효, 그 학생들의 refresh는 모두 끊긴다. 코드가 없던 학생은 새로 만든다. 하나라도
     * 그 학원 학생이 아니면 404
     */
    List<IssuedCode> regenerate(long academyId, List<Long> studentIds);

    /**
     * 한 학생을 지정한 번호로 재발급(ADR 0050). 형식이 틀리면 IllegalArgumentException(호출자가 400으로 먼저 막음). 학원에서 쓰는 번호(그 학생의 지금
     * 번호 포함)면 409 PERSONAL_CODE_TAKEN — 아무것도 바뀌지 않는다. 그 밖은 regenerate와 같다(학생 아님·다른 학원 404, 옛 번호 무효, refresh 모두
     * 끊김)
     */
    IssuedCode regenerateAs(long academyId, long studentId, String personalCode);

    /**
     * 반 카드 다시 보기(ADR 0054): 그 학원 학생만(학원 밖·학생 아닌 id는 빠짐), 이름 순(같으면 id 순). 학생마다 암호문을 풀어 로그인 해시와 맞을 때만 평문, 아니면
     * 그 학생만 null(학생 id와 이유 종류를 WARN, 예외 없음). 아무것도 바꾸지 않는다. 감사·반 소속 확인은 호출자
     */
    List<PersonalCodeCard> personalCodes(long academyId, Collection<Long> studentIds);

    StudentAccount find(long academyId, long studentId);

    /** 그 학원 학생만, 이름 순(같으면 id 순). 학원 밖·없는 id는 빠진다 */
    List<StudentAccount> findAll(long academyId, Collection<Long> studentIds);

    /**
     * findAll과 같은 학생(그 학원 학생만, 이름 순)을 명단으로: 계정 + 집계 조회에 넘길 범위 묶음. 진도·단어 집계를 읽는 다른 모듈은 이 묶음만 받는다(AcademyStudents)
     */
    StudentRoster roster(long academyId, Collection<Long> candidateIds);

    /**
     * inactive로 바뀌면 그 학생의 refresh를 모두 끊는다(코드는 그대로 — 결정 B). 퇴원이면 퇴원 시각과 퇴원시킨 사람(actorId)을, 되살리기면 그 칸을
     * 비운다(ADR 0057). actorId는 같은 학원의 실제 user id
     */
    StudentChangeResult change(long academyId, long studentId, long actorId, StudentChange change);

    /** 그 학원 퇴원생 한 쪽(ADR 0057): 퇴원 최근 순, 같은 시각 id 역순, 시각 없음은 맨 뒤. 행위자 확인은 부르는 쪽 */
    WithdrawnPage withdrawn(long academyId, int page, int size);

    /** 이름 부분 일치(앞뒤 공백 제거, %·_는 글자 그대로), 퇴원 포함, 이름 순, 최대 SEARCH_LIMIT명 */
    List<StudentAccount> searchByName(long academyId, String namePart);

    /** searchByName을 amongIds 안으로 좁힌 것(교사 찾기 — 담당 반 학생만, ADR 0056). 학원 밖 id는 빠진다. amongIds가 비면 빈 목록 */
    List<StudentAccount> searchByName(long academyId, String namePart, Collection<Long> amongIds);

    /** 그 학원 학생 id 전부(퇴원 포함) */
    List<Long> studentIds(long academyId);

    /**
     * 이름이 같은(앞뒤 공백 제거 뒤, 학생 표 정렬 utf8mb4_0900_ai_ci 기준 — 영문 대소문자·악센트 무시) 활성 학생, id 순. 명단 가져오기의 같은 이름 경고용(ADR
     * 0036). 빈 이름은 무시
     */
    List<StudentAccount> findActiveByNames(long academyId, Collection<String> names);
}
