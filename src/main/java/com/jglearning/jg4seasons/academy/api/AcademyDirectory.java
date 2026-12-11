package com.jglearning.jg4seasons.academy.api;

import java.time.ZoneId;
import java.util.Optional;

/** 다른 모듈이 쓰는 학원 조회. */
public interface AcademyDirectory {

    /** 학원 이름. 학원은 사용자·반의 FK라 반드시 있다 — 없으면 IllegalStateException */
    String nameOf(long academyId);

    /** 교재 사용권 적용 여부(false = 직영, 모든 권 무제한 — ADR 0031). 없는 학원은 데이터 오류라 IllegalStateException */
    boolean licenseEnforced(long academyId);

    /** 학원이 있고 정지(suspended)가 아니다. 학생 입장·세션 갱신 전에 확인한다 */
    boolean isActive(long academyId);

    /**
     * 학원 타임존(진도표·회차 열림의 "오늘"). settings가 없거나 timezone 키가 없으면 Asia/Seoul. 없는 학원·잘못된 ZoneId는 데이터 오류라
     * IllegalStateException
     */
    ZoneId zoneOf(long academyId);

    /**
     * 단어시험 사진 채점을 켠 학원인가. settings의 {@code features.wordTest}가 JSON true일 때만 true(키가 없거나 null·false면 꺼짐 — 기본 꺼짐). 없는 학원,
     * 객체가 아닌 settings·features, 불리언이 아닌 wordTest(문자열 "true" 등)는 데이터 오류라 IllegalStateException
     */
    boolean wordTestEnabled(long academyId);

    /**
     * 단어시험 채점 방식(ADR 0052). settings의 {@code wordTest.grading}이 {@code "ai"}면 AI, 없거나 null이면 SELF(기본 — 설정이 빠진 학원에서 AI 채점이
     * 돌지 않게). 객체가 아닌 wordTest, 문자열이 아니거나 모르는 grading("AI" 등)은 데이터 오류라 IllegalStateException
     */
    WordTestGrading wordTestGrading(long academyId);

    /**
     * 단어시험을 쓸 수 있는 반(ADR 0052, 학부모 동의를 받은 반만 넣는다). settings의 {@code wordTest.classIds}가 없거나 null이면 {@link
     * WordTestClassScope.All}(학원 전체), 배열이면 그 반 id들의 {@link WordTestClassScope.Only} — 빈 배열은 아무 반도 아님. 배열이 아니거나 정수가 아닌 원소,
     * 객체가 아닌 wordTest는 데이터 오류라 IllegalStateException(형식 실수를 "학원 전체"로 넘기지 않는다)
     */
    WordTestClassScope wordTestClassScope(long academyId);

    /** 프리토킹을 켠 학원인가. settings의 {@code features.talk}. 규칙은 wordTestEnabled와 같다(JSON true만 켜짐, 형식 오류는 IllegalStateException) */
    boolean talkEnabled(long academyId);

    /**
     * 프리토킹 구독이 있는가(1단계는 학원 단위 값 하나로 대신 — 3단계에서 권한 표로). settings의 {@code features.talkEntitled}. 규칙은 wordTestEnabled와
     * 같다
     */
    boolean talkEntitled(long academyId);

    /**
     * 관리 쓰기(교사 계정·담당 반·반 생성·변경·가입 코드 재발급)를 학원 단위로 줄 세운다: 학원 행을 FOR UPDATE로 잠근다. 호출한 트랜잭션 안에서만
     * 쓰고(MANDATORY), 그 트랜잭션의 첫 읽기보다 먼저 부른다 — REPEATABLE READ 스냅샷이 잠금을 얻은 뒤에 잡혀야 앞선 관리 쓰기의 결과를 본다. 담당
     * 교사 배정은 교사 행·반 행·class_teacher(FK로 user 행)를 경로마다 다른 순서로 잠그므로, 이 잠금 하나로 교착을 막는다. 학원이 없으면 아무것도
     * 하지 않는다(이어지는 활성 관리자 확인이 401로 막는다)
     */
    void lockForAdminWrite(long academyId);

    /** 상태와 무관하게 찾는다(개발 시드용) */
    Optional<Long> findIdBySlug(String slug);
}
