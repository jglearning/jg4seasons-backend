package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 학생 퇴원·되살리기의 상태 칸(ADR 0057): 퇴원은 status와 퇴원 시각·퇴원시킨 사람을 조건부 UPDATE 한 번으로, 되살리기는 칸을 비운다. 이미 그 상태면 아무것도
 * 바꾸지 않는다. UPDATE 뒤 다시 읽은 값으로 응답하고, 반 소속 끝내기·refresh 끊기도 DB에 반영된다
 */
@IntegrationTest
@Transactional
class StudentWithdrawStateTest {

    /** 소수 초 — DATETIME은 반올림하므로 내림해 저장하는지 본다 */
    static final Instant AT = Instant.parse("2026-03-02T01:00:00.700Z");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager entityManager;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long adminId;
    long otherAdminId;
    long teacherId;
    long classId;
    long studentId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("퇴원 칸 학원");
        adminId = data.staff(academyId, "가관리자", "admin");
        otherAdminId = data.staff(academyId, "나관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "가 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
        clock.set(AT);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 관리자가_퇴원시키면_시각과_퇴원시킨_사람이_채워지고_시각은_감사와_같다() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();

        Map<String, Object> row = row();
        assertThat(row).containsEntry("status", "inactive").containsEntry("deactivated_by", adminId);
        assertThat(jdbc.queryForObject(
                        "select count(*) from `user` u join audit_log a on a.target_id = u.id"
                                + " and a.action = 'STUDENT_DEACTIVATE' and a.created_at = u.deactivated_at"
                                + " where u.id = ? and second(u.deactivated_at) = 0",
                        Integer.class,
                        studentId))
                .isEqualTo(1);
    }

    @Test
    void 교사가_퇴원시키면_퇴원시킨_사람은_그_교사() {
        assertThat(patch(teacherId, UserRole.TEACHER, "{\"status\":\"inactive\"}"))
                .hasStatusOk();

        assertThat(row()).containsEntry("deactivated_by", teacherId);
    }

    @Test
    void 되살리면_칸이_빈다() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();

        MvcTestResult result = patch(adminId, UserRole.ADMIN, "{\"status\":\"active\"}");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("active");
        assertThat(row())
                .containsEntry("status", "active")
                .containsEntry("deactivated_at", null)
                .containsEntry("deactivated_by", null);
    }

    @Test
    void 이미_퇴원한_학생에게_다시_퇴원하면_시각_행위자_그대로_감사_안_늘어남() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();
        Object firstAt = row().get("deactivated_at");
        clock.set(AT.plusSeconds(3600));

        assertThat(patch(otherAdminId, UserRole.ADMIN, "{\"status\":\"inactive\"}"))
                .hasStatusOk();

        assertThat(row()).containsEntry("deactivated_at", firstAt).containsEntry("deactivated_by", adminId);
        assertThat(audits("STUDENT_DEACTIVATE")).isEqualTo(1);
    }

    @Test
    void 이름_변경과_퇴원을_한_요청으로_보내면_둘_다_반영되고_응답과_DB가_같다() {
        refreshToken();

        MvcTestResult result = patch(adminId, UserRole.ADMIN, "{\"name\":\"바뀐학생\",\"status\":\"inactive\"}");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.name").isEqualTo("바뀐학생");
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("inactive");
        Map<String, Object> row = row();
        assertThat(row).containsEntry("name", "바뀐학생").containsEntry("status", "inactive");
        assertThat(row.get("deactivated_at")).isNotNull();
        assertThat(enrollmentEnded()).isTrue();
        assertThat(refreshRevoked()).isTrue();
    }

    @Test
    void 퇴원하면_반_소속이_끝나고_refresh가_끊긴다() {
        refreshToken();

        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();

        assertThat(enrollmentEnded()).isTrue();
        assertThat(refreshRevoked()).isTrue();
    }

    @Test
    void 퇴원하면_updated_at이_DB에서_갱신된다() {
        LocalDateTime old = LocalDateTime.of(2020, 1, 1, 0, 0);
        jdbc.update("update `user` set updated_at = ? where id = ?", Timestamp.valueOf(old), studentId);

        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();

        entityManager.flush();
        Timestamp updated =
                jdbc.queryForObject("select updated_at from `user` where id = ?", Timestamp.class, studentId);
        assertThat(updated.toLocalDateTime()).isAfter(old);
    }

    @Test
    void 칸이_빈_퇴원생도_되살릴_수_있다() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", studentId);

        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"active\"}")).hasStatusOk();

        assertThat(row()).containsEntry("status", "active").containsEntry("deactivated_at", null);
        assertThat(audits("STUDENT_REACTIVATE")).isEqualTo(1);
    }

    @Test
    void 되살리면_STUDENT_REACTIVATE_감사_1행() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();

        assertThat(patch(otherAdminId, UserRole.ADMIN, "{\"status\":\"active\"}"))
                .hasStatusOk();

        assertThat(audits("STUDENT_REACTIVATE")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select actor_id from audit_log where action = 'STUDENT_REACTIVATE' and target_id = ?",
                        Long.class,
                        studentId))
                .isEqualTo(otherAdminId);
    }

    @Test
    void 퇴원_되살리기_다시_퇴원하면_새_시각과_새_행위자_감사는_퇴원_2행_되살리기_1행() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"inactive\"}")).hasStatusOk();
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"active\"}")).hasStatusOk();
        clock.set(AT.plusSeconds(3600));

        assertThat(patch(otherAdminId, UserRole.ADMIN, "{\"status\":\"inactive\"}"))
                .hasStatusOk();

        Map<String, Object> row = row();
        assertThat(row).containsEntry("status", "inactive").containsEntry("deactivated_by", otherAdminId);
        assertThat(jdbc.queryForObject("select deactivated_at from `user` where id = ?", Timestamp.class, studentId)
                        .toLocalDateTime())
                .as("DB에는 UTC 그대로, 초 내림")
                .isEqualTo(LocalDateTime.of(2026, 3, 2, 2, 0, 0));
        assertThat(audits("STUDENT_DEACTIVATE")).isEqualTo(2);
        assertThat(audits("STUDENT_REACTIVATE")).isEqualTo(1);
    }

    @Test
    void 이미_활성인_학생에게_되살리기는_감사_없음() {
        assertThat(patch(adminId, UserRole.ADMIN, "{\"status\":\"active\"}")).hasStatusOk();

        assertThat(audits("STUDENT_REACTIVATE")).isZero();
    }

    private MvcTestResult patch(long actorId, UserRole role, String body) {
        entityManager.flush();
        entityManager.clear();
        return mvc.patch()
                .uri("/api/v1/admin/students/" + studentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .cookie(cookies.access(actorId, role, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange();
    }

    private Map<String, Object> row() {
        entityManager.flush();
        return jdbc.queryForMap(
                "select name, status, deactivated_at, deactivated_by from `user` where id = ?", studentId);
    }

    private int audits(String action) {
        entityManager.flush();
        return jdbc.queryForObject(
                "select count(*) from audit_log where academy_id = ? and action = ? and target_id = ?",
                Integer.class,
                academyId,
                action,
                studentId);
    }

    private void refreshToken() {
        jdbc.update(
                "insert into refresh_token (user_id, token_hash, expires_at) values (?, ?, ?)",
                studentId,
                "a".repeat(63) + (studentId % 10),
                Timestamp.valueOf(LocalDateTime.of(2099, 1, 1, 0, 0)));
    }

    private boolean enrollmentEnded() {
        entityManager.flush();
        return jdbc.queryForObject(
                        "select count(*) from enrollment where class_id = ? and student_id = ? and left_at is null",
                        Integer.class,
                        classId,
                        studentId)
                == 0;
    }

    private boolean refreshRevoked() {
        entityManager.flush();
        return jdbc.queryForObject(
                        "select count(*) from refresh_token where user_id = ? and revoked_at is null",
                        Integer.class,
                        studentId)
                == 0;
    }
}
