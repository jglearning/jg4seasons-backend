package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * GET /teacher/classes/{classId}/word-tests/matrix — 반 학생 × 회차 묶음의 한 영역 마지막 제출(#140). 오늘 = 서울 2026-11-26 = seq 10, seq 11·12는 미래.
 * 기본 묶음은 9~16
 */
@IntegrationTest
@Transactional
class TeacherWordTestMatrixTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
    static final Instant NOON = Instant.parse("2026-11-26T03:00:00Z");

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
    long teacherId;
    long classId;
    long kim;
    long park;
    long lee;

    @BeforeEach
    void setUp() {
        clock.set(NOON);
        data = new TestData(jdbc);
        academyId = data.academy("단어시험 매트릭스 학원");
        settings(academyId, "{\"wordTest\":true}", null);
        teacherId = data.staff(academyId, "김교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "담당 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
        park = data.student(academyId, "박학생");
        kim = data.student(academyId, "김학생");
        lee = data.student(academyId, "이학생");
        for (long s : List.of(park, kim, lee)) {
            data.enroll(classId, s);
        }
        for (int seq = 1; seq <= 12; seq++) {
            data.session(classId, seq, code(seq), TODAY.plusDays(seq - 10), "scheduled");
        }
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 담당_교사는_범위_회차의_영역_마지막_제출을_본다() {
        item(1, "B");
        submission("ai", kim, 1, "B", 1, "graded", 3);
        long kimLatest = submission("self", kim, 1, "B", 2, "confirming", null);
        submission("ai", kim, 1, "A", 2, "graded", 4); // 다른 영역의 같은 시도 번호 — 칸에 섞이지 않아야(#140 리뷰 1)
        long parkOnly = submission("ai", park, 2, "B", 1, "graded", 2);

        MvcTestResult result = matrix(teacherId, UserRole.TEACHER, "section=B&fromSeq=1&toSeq=8");

        assertThat(result).hasStatusOk();
        var json = assertThat(result).bodyJson();
        json.extractingPath("$.class.id").isEqualTo((int) classId);
        json.extractingPath("$.students[*].name").isEqualTo(List.of("김학생", "박학생", "이학생"));
        json.extractingPath("$.sessions[*].seq").isEqualTo(List.of(1, 2, 3, 4, 5, 6, 7, 8));
        json.extractingPath("$.sessions[0].lesson.code").isEqualTo(code(1));
        json.extractingPath(cell(kim, 1) + ".id").isEqualTo((int) kimLatest);
        json.extractingPath(cell(kim, 1) + ".attemptNo").isEqualTo(2);
        json.extractingPath(cell(kim, 1) + ".status").isEqualTo("confirming");
        json.extractingPath(cell(kim, 1) + ".gradingMode").isEqualTo("self");
        json.doesNotHavePath(cell(kim, 2));
        json.extractingPath(cell(park, 2) + ".id").isEqualTo((int) parkOnly);
        json.extractingPath(cell(park, 2) + ".score").isEqualTo(2);
        json.extractingPath("$.cells['" + lee + "']").asMap().isEmpty();
    }

    @Test
    void 범위를_빼면_오늘_회차가_든_8개_묶음() {
        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.sessions[*].seq").isEqualTo(List.of(9, 10, 11, 12));
        json.extractingPath("$.sessions[1].isCurrent").isEqualTo(true);
        json.extractingPath("$.sessions[0].isCurrent").isEqualTo(false);
        json.extractingPath("$.sessions[0].status").isEqualTo("done");
        json.extractingPath("$.sessions[2].opened").isEqualTo(false);
        json.extractingPath("$.sessions[2].status").isEqualTo("scheduled");
    }

    @Test
    void 묶음_경계_오늘이_8이면_1부터_9면_9부터() {
        // 오늘 = seq 8(11-24)·9(11-25) — 묶음 시작 계산이 1 어긋나면 갈린다(#140 리뷰 4)
        clock.set(Instant.parse("2026-11-24T03:00:00Z"));
        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B"))
                .bodyJson()
                .extractingPath("$.sessions[*].seq")
                .isEqualTo(List.of(1, 2, 3, 4, 5, 6, 7, 8));

        clock.set(Instant.parse("2026-11-25T03:00:00Z"));
        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B"))
                .bodyJson()
                .extractingPath("$.sessions[*].seq")
                .isEqualTo(List.of(9, 10, 11, 12));
    }

    @Test
    void 떠난_학생과_소속이_어긋난_다른_학원_학생은_행도_칸도_없다() {
        // 제출 표에 학원 칸이 없어 학생 묶음만이 경계 — 명단 밖 학생의 제출은 칸에 나오면 안 된다(#140 리뷰 7)
        long stranger = data.student(data.academy("다른 학원"), "남의 학원 학생");
        data.enroll(classId, stranger);
        submission("ai", stranger, 10, "B", 1, "graded", 4);
        submission("ai", lee, 10, "B", 1, "graded", 4);
        data.leave(classId, lee);

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.students[*].id").isEqualTo(List.of((int) kim, (int) park));
        json.extractingPath("$.cells").asMap().containsOnlyKeys(String.valueOf(kim), String.valueOf(park));
    }

    @Test
    void 응답_JSON_키() {
        item(10, "B");
        submission("ai", kim, 10, "B", 1, "graded", 3);

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$").asMap().containsOnlyKeys("class", "sessions", "students", "cells", "summary");
        json.extractingPath("$.class").asMap().containsOnlyKeys("id", "name", "level");
        json.extractingPath("$.sessions[0]")
                .asMap()
                .containsOnlyKeys("seq", "lesson", "scheduledDate", "status", "isCurrent", "opened", "hasTest");
        json.extractingPath("$.sessions[0].lesson")
                .asMap()
                .containsOnlyKeys("code", "number", "title", "module", "groupLabel");
        // 교재 묶음(#177): 청취 매트릭스와 같은 회차 항목
        json.extractingPath("$.sessions[0].lesson").asMap().satisfies(lesson -> {
            int module = ((Integer) lesson.get("number") - 1) / 8 + 1;
            assertThat(lesson.get("module")).isEqualTo(module);
            assertThat(lesson.get("groupLabel")).isEqualTo("겨울 " + module);
        });
        json.extractingPath("$.students[0]").asMap().containsOnlyKeys("id", "name", "school", "grade");
        json.extractingPath(cell(kim, 10))
                .asMap()
                .containsOnlyKeys("id", "status", "gradingMode", "score", "total", "attemptNo", "submittedAt");
        json.extractingPath("$.summary").asMap().containsOnlyKeys("submitted", "confirming");
    }

    @Test
    void 휴강_행은_열이_없다() {
        jdbc.update("update class_session set status = 'cancelled' where class_id = ? and seq = 3", classId);

        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B&fromSeq=1&toSeq=8"))
                .bodyJson()
                .extractingPath("$.sessions[*].seq")
                .isEqualTo(List.of(1, 2, 4, 5, 6, 7, 8));
    }

    @Test
    void hasTest는_요청한_영역_문항만_본다() {
        item(1, "B");
        item(2, "A");

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B&fromSeq=1&toSeq=3"))
                .bodyJson();

        json.extractingPath("$.sessions[*].hasTest").isEqualTo(List.of(true, false, false));
    }

    @Test
    void 열리지_않은_회차도_제출이_있으면_칸이_있다() {
        long future = submission("ai", kim, 11, "B", 1, "pending", null);

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B&fromSeq=9&toSeq=16"))
                .bodyJson();

        json.extractingPath("$.sessions[2].opened").isEqualTo(false);
        json.extractingPath(cell(kim, 11) + ".id").isEqualTo((int) future);
    }

    @Test
    void 요약은_오늘_회차의_낸_학생과_표시_대기() {
        item(10, "B");
        submission("ai", kim, 10, "B", 1, "graded", 3);
        submission("self", park, 10, "B", 1, "confirming", null);
        submission("ai", lee, 9, "B", 1, "graded", 1); // 오늘 회차가 아님

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.summary.submitted").isEqualTo(2);
        json.extractingPath("$.summary.confirming").isEqualTo(1);
    }

    @Test
    void 정답만_보기_제출은_낸_학생으로_세고_표시_대기는_아니다() {
        item(10, "B");
        long kimView = submission("view", kim, 10, "B", 1, "submitted", null);

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.summary.submitted").isEqualTo(1);
        json.extractingPath("$.summary.confirming").isEqualTo(0);
        json.extractingPath(cell(kim, 10) + ".id").isEqualTo((int) kimView);
        json.extractingPath(cell(kim, 10) + ".status").isEqualTo("submitted");
        json.extractingPath(cell(kim, 10) + ".gradingMode").isEqualTo("view");
        json.hasPathSatisfying(cell(kim, 10) + ".score", v -> assertThat(v).isNull());
    }

    @Test
    void 시험은_있는데_아무도_안_냈으면_요약은_0() {
        // null 조건은 범위 밖·개강 전·문항 없음 셋뿐 — 0명은 칩을 0으로 보여야 한다(#140 리뷰 3)
        item(10, "B");

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.summary.submitted").isEqualTo(0);
        json.extractingPath("$.summary.confirming").isEqualTo(0);
    }

    @Test
    void 오늘_회차가_범위_밖이면_요약은_null() {
        item(10, "B");
        submission("ai", kim, 10, "B", 1, "graded", 3);

        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B&fromSeq=1&toSeq=8"))
                .bodyJson()
                .hasPathSatisfying("$.summary", v -> assertThat(v).isNull());
    }

    @Test
    void 오늘_회차에_이_영역_시험이_없으면_요약은_null() {
        item(10, "A");

        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B"))
                .bodyJson()
                .hasPathSatisfying("$.summary", v -> assertThat(v).isNull());
    }

    @Test
    void 개강_전이면_요약은_null이고_첫_묶음() {
        clock.set(Instant.parse("2026-11-01T03:00:00Z"));
        item(1, "B");

        var json = assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).bodyJson();

        json.extractingPath("$.sessions[*].seq").isEqualTo(List.of(1, 2, 3, 4, 5, 6, 7, 8));
        json.hasPathSatisfying("$.summary", v -> assertThat(v).isNull());
    }

    @Test
    void 학원_기능이_꺼지면_404_FEATURE_DISABLED() {
        settings(academyId, "{}", null);

        assertNotFound(matrix(teacherId, UserRole.TEACHER, "section=B"), "FEATURE_DISABLED");
    }

    @Test
    void 허용_반_목록_밖이면_404_FEATURE_DISABLED() {
        long otherClass = data.clazz(academyId, "L2-B1", "다른 반", TestData.uniqueAccessCode(), "active");
        settings(academyId, "{\"wordTest\":true}", "[" + otherClass + "]");

        MvcTestResult result = matrix(teacherId, UserRole.TEACHER, "section=B");
        assertNotFound(result, "FEATURE_DISABLED");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("단어시험을 쓸 수 없는 반이에요");

        settings(academyId, "{\"wordTest\":true}", "[]");
        assertNotFound(matrix(teacherId, UserRole.TEACHER, "section=B"), "FEATURE_DISABLED");
    }

    @Test
    void 허용_반_목록_안이거나_설정이_없으면_200() {
        settings(academyId, "{\"wordTest\":true}", "[" + classId + "]");
        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).hasStatusOk();

        settings(academyId, "{\"wordTest\":true}", null);
        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).hasStatusOk();
    }

    @Test
    void 다른_학원_교사는_404_NOT_FOUND() {
        long otherAcademy = data.academy("다른 학원");
        settings(otherAcademy, "{\"wordTest\":true}", null);
        long otherTeacher = data.staff(otherAcademy, "다른 교사", "teacher");

        assertNotFound(matrix(otherTeacher, UserRole.TEACHER, otherAcademy, "section=B"), "NOT_FOUND");
    }

    @Test
    void 다른_학원_관리자는_404_NOT_FOUND() {
        // 관리자 갈래(학원 반 전부)도 학원 경계는 지킨다(#140 리뷰 8)
        long otherAcademy = data.academy("관리자 다른 학원");
        settings(otherAcademy, "{\"wordTest\":true}", null);
        long otherAdmin = data.staff(otherAcademy, "다른 관리자", "admin");

        assertNotFound(matrix(otherAdmin, UserRole.ADMIN, otherAcademy, "section=B"), "NOT_FOUND");
    }

    @Test
    void 담당이_아닌_반은_404() {
        long notMine = data.staff(academyId, "옆 반 교사", "teacher");

        assertNotFound(matrix(notMine, UserRole.TEACHER, "section=B"), "NOT_FOUND");
    }

    @Test
    void 다른_학원_반은_그_학원_기능이_꺼져도_404_NOT_FOUND() {
        // 범위 검사가 기능·허용 반 검사보다 먼저 — 순서가 뒤집히면 FEATURE_DISABLED로 반의 존재와 무관한 답이 나온다
        long otherAcademy = data.academy("꺼진 학원");
        long otherTeacher = data.staff(otherAcademy, "꺼진 학원 교사", "teacher");
        settings(otherAcademy, "{}", null);
        assertNotFound(matrix(otherTeacher, UserRole.TEACHER, otherAcademy, "section=B"), "NOT_FOUND");

        settings(otherAcademy, "{\"wordTest\":true}", "[]");
        assertNotFound(matrix(otherTeacher, UserRole.TEACHER, otherAcademy, "section=B"), "NOT_FOUND");
    }

    @Test
    void 담당이_아닌_반이_허용_반_밖이어도_404_NOT_FOUND() {
        long notMine = data.staff(academyId, "옆 반 교사", "teacher");
        settings(academyId, "{\"wordTest\":true}", "[]");

        assertNotFound(matrix(notMine, UserRole.TEACHER, "section=B"), "NOT_FOUND");
    }

    @Test
    void 끝난_담당_반은_교사_404_관리자_200() {
        // 칸을 누르면 여는 제출 상세(D-6)의 교사 범위가 진행 중 반이라 표도 같게(사용자 12/12 결정 a)
        jdbc.update("update `class` set status = 'finished' where id = ?", classId);
        long adminId = data.staff(academyId, "관리자", "admin");

        assertNotFound(matrix(teacherId, UserRole.TEACHER, "section=B"), "NOT_FOUND");
        assertThat(matrix(adminId, UserRole.ADMIN, "section=B")).hasStatusOk();
    }

    @Test
    void 비활성_교사는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);

        assertThat(matrix(teacherId, UserRole.TEACHER, "section=B")).hasStatus(401);
    }

    @Test
    void 영역과_범위_형식이_틀리면_400() {
        for (String query : List.of(
                "section=E",
                "section=b",
                "",
                "section=B&fromSeq=1",
                "section=B&toSeq=8",
                "section=B&fromSeq=5&toSeq=4",
                "section=B&fromSeq=0&toSeq=8",
                "section=B&fromSeq=1&toSeq=100")) {
            MvcTestResult result = matrix(teacherId, UserRole.TEACHER, query);
            assertThat(result).as(query).hasStatus(400);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
        }
    }

    @Test
    void 학생은_403() {
        MvcTestResult result = mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + "/word-tests/matrix?section=B")
                .cookie(cookies.studentAccess(kim, academyId))
                .exchange();

        assertThat(result).hasStatus(403);
    }

    private MvcTestResult matrix(long userId, UserRole role, String query) {
        return matrix(userId, role, academyId, query);
    }

    private MvcTestResult matrix(long userId, UserRole role, long academy, String query) {
        return mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + "/word-tests/matrix?" + query)
                .cookie(cookies.access(userId, role, academy))
                .exchange();
    }

    private static void assertNotFound(MvcTestResult result, String code) {
        assertThat(result).hasStatus(404);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    /** features와 허용 반(null이면 wordTest 칸 없음 = 학원 전체) */
    private void settings(long academy, String features, String classIds) {
        String wordTest = classIds == null ? "" : ",\"wordTest\":{\"classIds\":" + classIds + "}";
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":" + features + wordTest + "}",
                academy);
    }

    private static String code(int seq) {
        return String.format("L2-B1-%02d", seq);
    }

    private String cell(long student, int seq) {
        return "$.cells['" + student + "']['" + code(seq) + "']";
    }

    private void item(int seq, String section) {
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, ?, 1, '뜻', 'word')",
                data.lessonId(code(seq)),
                section);
    }

    private long submission(
            String gradingMode, long student, int seq, String section, int attempt, String status, Integer score) {
        jdbc.update(
                "insert into word_test_submission (grading_mode, client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, score, total, created_at) values (?, ?, ?, ?, ?, ?, 'homework/k.jpg', ?, ?, 4, ?)",
                gradingMode,
                UUID.randomUUID().toString(),
                student,
                data.lessonId(code(seq)),
                section,
                attempt,
                status,
                score,
                LocalDateTime.of(2026, 11, 26, 3, 0));
        return jdbc.queryForObject("select last_insert_id()", Long.class);
    }
}
