package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/** 5.2 퇴원생 목록(ADR 0057): 그 학원 퇴원 학생만, 퇴원 최근 순(같은 시각 id 역순, 시각 없음은 맨 뒤), 관리자만 */
@IntegrationTest
@Transactional
class WithdrawnStudentsTest {

    static final String URL = "/api/v1/admin/students/withdrawn";
    static final LocalDateTime T1 = LocalDateTime.of(2026, 3, 2, 9, 0, 0);
    static final LocalDateTime T2 = LocalDateTime.of(2026, 4, 6, 10, 30, 0);

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long adminId;
    long teacherId;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("퇴원생 목록 학원");
        adminId = data.staff(academyId, "가관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
    }

    @Test
    void 퇴원_최근_순_같은_시각은_id_역순_null은_맨_뒤() {
        long old = withdrawn("가", T1, adminId);
        long noAt = withdrawn("나", null, null);
        long sameA = withdrawn("다", T2, adminId);
        long sameB = withdrawn("라", T2, adminId);

        MvcTestResult result = list("");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(4);
        assertThat(result).bodyJson().extractingPath("$.items[*].id").isEqualTo(ids(sameB, sameA, old, noAt));
    }

    @Test
    void 페이지_경계와_total() {
        long a = withdrawn("가", T1, adminId);
        long b = withdrawn("나", T1.plusDays(1), adminId);
        long c = withdrawn("다", T1.plusDays(2), adminId);

        MvcTestResult first = list("?page=0&size=2");
        MvcTestResult second = list("?page=1&size=2");

        assertThat(first).bodyJson().extractingPath("$.total").isEqualTo(3);
        assertThat(first).bodyJson().extractingPath("$.items[*].id").isEqualTo(ids(c, b));
        assertThat(second).bodyJson().extractingPath("$.total").isEqualTo(3);
        assertThat(second).bodyJson().extractingPath("$.items[*].id").isEqualTo(ids(a));
    }

    @Test
    void 되살린_학생은_빠진다() {
        long student = withdrawn("가", T1, adminId);
        jdbc.update(
                "update `user` set status = 'active', deactivated_at = null, deactivated_by = null where id = ?",
                student);

        assertThat(list("")).bodyJson().extractingPath("$.total").isEqualTo(0);
    }

    @Test
    void 교사가_퇴원시킨_학생의_withdrawnBy는_그_교사_id_이름() {
        long student = withdrawn("가학생", T1, teacherId);
        jdbc.update("update `user` set school = 'A중', grade = '중1' where id = ?", student);

        MvcTestResult result = list("");

        assertThat(result).bodyJson().extractingPath("$.items[0].name").isEqualTo("가학생");
        assertThat(result).bodyJson().extractingPath("$.items[0].school").isEqualTo("A중");
        assertThat(result).bodyJson().extractingPath("$.items[0].grade").isEqualTo("중1");
        assertThat(result).bodyJson().extractingPath("$.items[0].withdrawnAt").isEqualTo("2026-03-02T09:00:00Z");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0].withdrawnBy.id")
                .isEqualTo((int) teacherId);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0].withdrawnBy.name")
                .isEqualTo("가교사");
    }

    @Test
    void 칸이_빈_퇴원생은_withdrawnAt_withdrawnBy_school_grade_null() {
        withdrawn("가", null, null);

        MvcTestResult result = list("");

        assertThat(result).bodyJson().extractingPath("$.items[0].withdrawnAt").isNull();
        assertThat(result).bodyJson().extractingPath("$.items[0].withdrawnBy").isNull();
        assertThat(result).bodyJson().extractingPath("$.items[0].school").isNull();
        assertThat(result).bodyJson().extractingPath("$.items[0].grade").isNull();
    }

    @Test
    void 다른_학원_퇴원생은_안_보인다() {
        long other = data.academy("다른 학원");
        long otherAdmin = data.staff(other, "나관리자", "admin");
        long theirs = data.student(other, "남의 학생");
        markWithdrawn(theirs, T1, otherAdmin);
        long mine = withdrawn("가", T1, adminId);

        MvcTestResult result = list("");

        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.items[*].id").isEqualTo(ids(mine));
    }

    @Test
    void 활성_학생과_비활성_직원과_비활성_미리보기_학생은_안_보인다() {
        data.student(academyId, "활성 학생");
        long idleTeacher = data.staff(academyId, "쉬는교사", "teacher");
        jdbc.update("update `user` set status = 'inactive' where id = ?", idleTeacher);
        long preview = data.previewStudent(academyId);
        jdbc.update("update `user` set status = 'inactive' where id = ?", preview);

        assertThat(list("")).bodyJson().extractingPath("$.total").isEqualTo(0);
    }

    @Test
    void withdrawn은_students_id_경로로_잡히지_않는다() {
        MvcTestResult result = list("");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @Test
    void 퇴원_API로_퇴원시킨_학생이_초_내림_시각과_퇴원시킨_사람으로_보인다() {
        long student = data.student(academyId, "가학생");
        clock.set(Instant.parse("2026-03-02T01:00:00.700Z"));
        assertThat(mvc.patch()
                        .uri("/api/v1/admin/students/" + student)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"inactive\"}")
                        .cookie(cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .exchange())
                .hasStatusOk();

        MvcTestResult result = list("");

        assertThat(result).bodyJson().extractingPath("$.items[0].id").isEqualTo((int) student);
        assertThat(result).bodyJson().extractingPath("$.items[0].withdrawnAt").isEqualTo("2026-03-02T01:00:00Z");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0].withdrawnBy.id")
                .isEqualTo((int) adminId);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0].withdrawnBy.name")
                .isEqualTo("가관리자");
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=1", "?size=100", "?page=100000", "?page=100000&size=100"})
    void 범위_끝_page_size는_200(String query) {
        withdrawn("가", T1, adminId);

        MvcTestResult result = list(query);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(1);
    }

    @Test
    void 마지막_쪽을_넘긴_page는_빈_목록이고_total은_그대로() {
        withdrawn("가", T1, adminId);
        withdrawn("나", T1.plusDays(1), adminId);
        withdrawn("다", T1.plusDays(2), adminId);

        MvcTestResult result = list("?page=5&size=2");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(3);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=0", "?size=101", "?page=-1", "?page=100001"})
    void 범위_밖_page_size는_400_VALIDATION(String query) {
        MvcTestResult result = list(query);

        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
    }

    @Test
    void 교사는_403() {
        assertThat(send(teacherId, UserRole.TEACHER, "")).hasStatus(403);
    }

    @Test
    void 비활성_관리자는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", adminId);

        assertThat(list("")).hasStatus(401);
    }

    private MvcTestResult list(String query) {
        return send(adminId, UserRole.ADMIN, query);
    }

    private MvcTestResult send(long userId, UserRole role, String query) {
        return mvc.get()
                .uri(URL + query)
                .cookie(cookies.access(userId, role, academyId))
                .exchange();
    }

    private long withdrawn(String name, LocalDateTime at, Long by) {
        long id = data.student(academyId, name);
        markWithdrawn(id, at, by);
        return id;
    }

    private void markWithdrawn(long id, LocalDateTime at, Long by) {
        jdbc.update(
                "update `user` set status = 'inactive', deactivated_at = ?, deactivated_by = ? where id = ?",
                at == null ? null : Timestamp.valueOf(at),
                by,
                id);
    }

    private static java.util.List<Integer> ids(long... ids) {
        return java.util.Arrays.stream(ids).mapToObj(id -> (int) id).toList();
    }
}
