package com.jglearning.jg4seasons;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 사용량 집계 대상 학생(enrolled_students)의 경우를 한 학원에 만든다. 뷰(usage_today)와 일별 저장 작업이 같은 데이터로 같은 수를 내는지 보려고 함께 쓴다.
 *
 * <p>집계 대상 = 활성 학생 중, 같은 학원의 진행 중인 반에 지금 속한 학생(ADR 0041). 이 준비에서는 counted 두 명만 해당한다.
 */
public final class UsageFixtures {

    /** 집계 대상 학생 수 */
    public static final int ENROLLED = 2;

    private UsageFixtures() {}

    /** 세션 하나와 그 세션의 구간 하나를 저장 시각(UTC)을 정해 넣는다. 세션은 1분 전에 시작, last_seen_at = 구간 저장 시각(flush와 같은 순서) */
    public static void heard(JdbcTemplate jdbc, long studentId, long trackId, Instant savedAt) {
        LocalDateTime saved = LocalDateTime.ofInstant(savedAt, ZoneOffset.UTC);
        String clientSessionId = UUID.randomUUID().toString();
        jdbc.update(
                "insert into listening_session (client_session_id, student_id, track_id, started_at, last_seen_at,"
                        + " created_at) values (?, ?, ?, ?, ?, ?)",
                clientSessionId,
                studentId,
                trackId,
                saved.minusMinutes(1),
                saved,
                saved.minusMinutes(1));
        jdbc.update(
                "insert into listening_segment (listening_session_id, start_ms, end_ms, recorded_at, created_at)"
                        + " select id, 0, 1000, ?, ? from listening_session where client_session_id = ?",
                saved,
                saved,
                clientSessionId);
    }

    /** 처음 완료한 시각을 정해 회차 완료 행을 넣는다 */
    public static void completed(JdbcTemplate jdbc, long studentId, long lessonId, Instant at) {
        jdbc.update(
                "insert into lesson_progress (student_id, lesson_id, status, completed_at) values (?, ?, 'completed', ?)",
                studentId,
                lessonId,
                LocalDateTime.ofInstant(at, ZoneOffset.UTC));
    }

    /**
     * @param academyId 집계할 학원
     * @param otherAcademyId 다른 학원(그 학원의 반에만 속한 학생을 만들 때)
     * @param all 만든 학생 전부(학원 A 소속, 퇴원·비활성 포함)
     * @param counted 집계 대상: 반 하나에 속한 학생, 두 반에 속한 학생(1명으로 셈)
     * @param left 반을 나간 학생(enrollment.left_at)
     * @param inactive 비활성 학생(user.status = inactive)
     */
    public record Enrolled(
            long academyId, long otherAcademyId, List<Long> all, List<Long> counted, long left, long inactive) {}

    public static Enrolled enrolledCases(TestData data, JdbcTemplate jdbc, long academyId, long otherAcademyId) {
        long active1 = data.clazz(academyId, "L2-B1", "진행 반 1", TestData.uniqueAccessCode(), "active");
        long active2 = data.clazz(academyId, "L2-B1", "진행 반 2", TestData.uniqueAccessCode(), "active");
        long finished = data.clazz(academyId, "L2-B1", "끝난 반", TestData.uniqueAccessCode(), "finished");
        long otherClass = data.clazz(otherAcademyId, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");

        long one = data.student(academyId, "한 반");
        data.enroll(active1, one);

        long two = data.student(academyId, "두 반");
        data.enroll(active1, two);
        data.enroll(active2, two);

        long left = data.student(academyId, "나간 학생");
        data.enroll(active1, left);
        data.leave(active1, left);

        long inactive = data.student(academyId, "비활성");
        data.enroll(active1, inactive);
        jdbc.update("update `user` set status = 'inactive' where id = ?", inactive);

        long finishedOnly = data.student(academyId, "끝난 반만");
        data.enroll(finished, finishedOnly);

        long otherAcademyClassOnly = data.student(academyId, "다른 학원 반만");
        data.enroll(otherClass, otherAcademyClassOnly);

        long noClass = data.student(academyId, "반 없음");

        return new Enrolled(
                academyId,
                otherAcademyId,
                List.of(one, two, left, inactive, finishedOnly, otherAcademyClassOnly, noClass),
                List.of(one, two),
                left,
                inactive);
    }
}
