package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 교사 × 반 미리보기 학생 만들기·처음부터 다시(ADR 0047, #112). 동시 요청은 PreviewStudentCommitTest. */
@IntegrationTest
@Transactional
class PreviewStudentServiceTest {

    @Autowired
    PreviewStudentService service;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TokenIssuer tokens;

    TestData data;
    long academyId;
    long classId;
    long teacherA;
    long teacherB;
    long otherTeacher;
    long adminId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("미리보기 학원");
        classId = data.clazz(academyId, "L2-B1", "그린 A반", TestData.uniqueAccessCode(), "active");
        teacherA = data.staff(academyId, "김교사", "teacher");
        teacherB = data.staff(academyId, "박교사", "teacher");
        otherTeacher = data.staff(academyId, "이교사", "teacher");
        adminId = data.staff(academyId, "관리자", "admin");
        data.assignTeacher(classId, teacherA);
        data.assignTeacher(classId, teacherB);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private static void assertNotFound(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }

    @Test
    void 처음_부르면_만들고_두번째는_같은_학생() {
        long first = service.ensure(academyId, teacherA, classId);
        long second = service.ensure(academyId, teacherA, classId);

        assertThat(second).isEqualTo(first);
        assertThat(jdbc.queryForObject("select role from `user` where id = ?", String.class, first))
                .isEqualTo("preview_student");
        assertThat(count("select count(*) from auth_identity where user_id = ?", first))
                .isZero();
        assertThat(count("select count(*) from `user` where academy_id = ? and role = 'preview_student'", academyId))
                .isEqualTo(1);
    }

    @Test
    void 교사마다_다른_학생() {
        assertThat(service.ensure(academyId, teacherA, classId))
                .isNotEqualTo(service.ensure(academyId, teacherB, classId));
    }

    @Test
    void 관리자는_담당이_아닌_반도_만든다() {
        long preview = service.ensure(academyId, adminId, classId);

        assertThat(count("select count(*) from class_preview where owner_id = ? and student_id = ?", adminId, preview))
                .isEqualTo(1);
    }

    @Test
    void 담당이_아닌_교사는_404() {
        assertNotFound(() -> service.ensure(academyId, otherTeacher, classId));
        assertNotFound(() -> service.reset(academyId, otherTeacher, classId));
    }

    @Test
    void 다른_학원_반은_404() {
        long otherAcademy = data.academy("다른 학원");
        long otherAdmin = data.staff(otherAcademy, "다른 관리자", "admin");

        assertNotFound(() -> service.ensure(otherAcademy, otherAdmin, classId));
        assertNotFound(() -> service.reset(otherAcademy, otherAdmin, classId));
    }

    @Test
    void 끝난_반은_교사도_관리자도_404() {
        // ensure로 만들면 반이 영속성 컨텍스트에 남아 아래 jdbc 상태 변경이 가려짐(시험 트랜잭션 하나) — jdbc로 넣음
        long before = data.previewStudent(academyId);
        jdbc.update(
                "insert into class_preview (academy_id, class_id, owner_id, student_id) values (?, ?, ?, ?)",
                academyId,
                classId,
                teacherB,
                before);
        jdbc.update("update `class` set status = 'finished' where id = ?", classId);

        assertNotFound(() -> service.ensure(academyId, teacherA, classId));
        assertNotFound(() -> service.ensure(academyId, adminId, classId));
        assertNotFound(() -> service.reset(academyId, teacherB, classId));
        assertThat(count("select count(*) from `user` where academy_id = ? and role = 'preview_student'", academyId))
                .as("끝나기 전에 만든 하나만")
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from `user` where id = ?", String.class, before))
                .as("reset이 막혀 옛 학생도 그대로")
                .isEqualTo("active");
    }

    @Test
    void reset하면_새_학생이고_옛_학생은_비활성이며_refresh가_끊긴다() {
        long old = service.ensure(academyId, teacherA, classId);
        tokens.issue(old, UserRole.PREVIEW_STUDENT, academyId, "test");
        heard(old);
        // 실패할 수 있는 단언이 되도록 옛 학생의 기록·살아 있는 refresh가 있는 상태에서 시작
        assertThat(count("select count(*) from refresh_token where user_id = ? and revoked_at is null", old))
                .isEqualTo(1);
        assertThat(count("select count(*) from track_progress where student_id = ?", old))
                .isEqualTo(1);

        long next = service.reset(academyId, teacherA, classId);

        assertThat(next).isNotEqualTo(old);
        assertThat(jdbc.queryForObject("select status from `user` where id = ?", String.class, old))
                .isEqualTo("inactive");
        assertThat(count("select count(*) from refresh_token where user_id = ? and revoked_at is null", old))
                .isZero();
        assertThat(count("select student_id from class_preview where class_id = ? and owner_id = ?", classId, teacherA))
                .isEqualTo(next);
        assertThat(count("select count(*) from track_progress where student_id = ?", next))
                .isZero();
        assertThat(count("select count(*) from lesson_progress where student_id = ?", next))
                .isZero();
        // 처음부터 다시는 기록을 지우지 않는다(원본은 추가만 — ADR-06)
        assertThat(count(
                        "select count(*) from listening_segment g join listening_session s"
                                + " on s.id = g.listening_session_id where s.student_id = ?",
                        old))
                .isEqualTo(1);
        assertThat(count("select count(*) from track_progress where student_id = ?", old))
                .isEqualTo(1);
    }

    /** 옛 미리보기 학생이 들은 기록: 세션·구간 하나, 트랙·회차 집계 */
    private void heard(long student) {
        long trackId = data.lessonContent("L2-B1-05", 1, 2, List.of("us_w")).get("p1:us_w");
        jdbc.update(
                "insert into listening_session (client_session_id, student_id, track_id, started_at, last_seen_at)"
                        + " values (?, ?, ?, '2026-12-05 03:00:00', '2026-12-05 03:01:00')",
                UUID.randomUUID().toString(),
                student,
                trackId);
        long sessionId = count("select last_insert_id()");
        jdbc.update(
                "insert into listening_segment (listening_session_id, start_ms, end_ms, recorded_at)"
                        + " values (?, 0, 1000, '2026-12-05 03:01:00')",
                sessionId);
        jdbc.update(
                "insert into track_progress (student_id, track_id, merged_ranges, last_played_at)"
                        + " values (?, ?, '[[0,1000]]', '2026-12-05 03:01:00')",
                student,
                trackId);
        jdbc.update(
                "insert into lesson_progress (student_id, lesson_id, status) values (?, ?, 'in_progress')",
                student,
                data.lessonId("L2-B1-05"));
    }

    @Test
    void 미리보기가_없을_때_reset은_만들기와_같다() {
        long created = service.reset(academyId, teacherA, classId);

        assertThat(service.ensure(academyId, teacherA, classId)).isEqualTo(created);
    }
}
