package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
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
    }

    @Test
    void 끝난_반은_교사도_관리자도_404() {
        jdbc.update("update `class` set status = 'finished' where id = ?", classId);

        assertNotFound(() -> service.ensure(academyId, teacherA, classId));
        assertNotFound(() -> service.ensure(academyId, adminId, classId));
        assertThat(count("select count(*) from `user` where academy_id = ? and role = 'preview_student'", academyId))
                .isZero();
    }

    @Test
    void reset하면_새_학생이고_옛_학생은_비활성이며_refresh가_끊긴다() {
        long old = service.ensure(academyId, teacherA, classId);
        tokens.issue(old, UserRole.PREVIEW_STUDENT, academyId, "test");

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
    }

    @Test
    void 미리보기가_없을_때_reset은_만들기와_같다() {
        long created = service.reset(academyId, teacherA, classId);

        assertThat(service.ensure(academyId, teacherA, classId)).isEqualTo(created);
    }
}
