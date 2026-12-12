package com.jglearning.jg4seasons.wordtest.api;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 교사 조회용 단어시험 결과(D-5·D-6). 제출·답안 표에 학원 칸이 없어 학원 경계는 학생 묶음(AcademyStudents)만 — 묶음 밖 학생의 제출은 없는 것과 같다. 담당 반 범위는
 * 부르는 쪽(teacher)이 묶음을 만들 때 정한다. 교사에게는 unclear 문항에도 정답을 준다(사진을 보고 판단)
 */
public interface WordTestResults {

    /** 학원이 비활성이면 401, 기능이 꺼져 있으면 404 FEATURE_DISABLED(ApiException) */
    void requireEnabled(long academyId);

    /**
     * requireEnabled에 더해 이 반이 허용 반(settings {@code wordTest.classIds})이 아니면 404 FEATURE_DISABLED. 학원이 비활성이면 401. 반이 그 학원·범위
     * 안인지는 부르는 쪽이 먼저 확인한다(교사 반 매트릭스 #140)
     */
    void requireClassEnabled(long academyId, long classId);

    /** 그 회차·영역에 시험지(문항)가 있는지. section은 A~D(대문자) */
    boolean hasItems(long lessonId, String section);

    /** 학생별 그 회차·영역의 마지막 시도. 제출이 없는 학생은 키가 없다 */
    Map<Long, Summary> latestOf(AcademyStudents students, long lessonId, String section);

    /** 학생 id → 회차 id → 그 영역의 마지막 시도(쿼리 한 번). 제출이 없는 학생·회차는 키가 없다. section은 A~D(대문자) */
    Map<Long, Map<Long, Summary>> latestOf(AcademyStudents students, Collection<Long> lessonIds, String section);

    /** 주어진 회차 중 그 영역 시험지(문항)가 있는 회차. section은 A~D(대문자) */
    Set<Long> lessonsWithItems(Collection<Long> lessonIds, String section);

    /** 묶음 안 학생의 제출만. 밖이거나 없으면 empty */
    Optional<Detail> detailOf(AcademyStudents students, long submissionId);

    /**
     * @param status pending·grading·graded·failed, 스스로 채점 제출은 confirming(표시 대기)·graded(ADR 0052). rejected는 2단계
     * @param gradingMode self·ai. 제출 행의 값(학원 설정이 바뀌어도 그대로)
     * @param score graded가 아니면 null
     * @param confirming 스스로 채점 표시 대기(status confirming)인가. 부르는 쪽이 상태 문자열을 다시 비교하지 않게 wordtest가 판정
     */
    record Summary(
            long id,
            String status,
            String gradingMode,
            Integer score,
            int total,
            int attemptNo,
            Instant submittedAt,
            boolean confirming) {}

    /**
     * @param gradingMode self·ai. 제출 행의 값(학원 설정이 바뀌어도 그대로)
     * @param items 번호 순, graded가 아니면 null
     * @param imageUrl 짧은 서명 주소(5분), 사진 키가 없거나 저장소가 주소를 주지 않으면(로컬) null. 서명 실패는 예외(500)
     * @param markEditCount 학생이 표시를 고친 횟수(저장 이력 수 − 1). 스스로 채점이 아니거나 표시 전이면 null
     */
    record Detail(
            long id,
            long studentId,
            String lessonCode,
            String section,
            int attemptNo,
            String status,
            String gradingMode,
            Integer score,
            int total,
            Instant submittedAt,
            Instant gradedAt,
            List<Item> items,
            String imageUrl,
            Integer markEditCount) {}

    /**
     * @param written 읽은 글자, 빈칸·읽을 수 없음이면 ""
     * @param result correct·wrong·blank·unclear
     * @param answer 정답(unclear에도)
     */
    record Item(int no, String prompt, String written, String result, String answer) {}
}
