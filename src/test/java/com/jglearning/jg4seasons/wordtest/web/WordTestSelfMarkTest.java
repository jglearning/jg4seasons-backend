package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * PUT /word-tests/submissions/{id}/self-marks(ADR 0052): 틀린 번호 목록을 칸별로 저장. 첫 저장은 늘 변경(빈 목록이면 전부 맞음), 같은 목록 재전송은 이력 없음,
 * graded_at은 첫 저장 시각. 제출 행은 SQL로 만든다(API로 내면 테스트 트랜잭션에 학원 엔티티가 남아 설정을 바꾼 확인이 헛돈다). 1회차 B 문항 5개(지어낸 것)
 */
@IntegrationTest
@Transactional
class WordTestSelfMarkTest {

    static final String TODAY = "L2-B1-01";
    static final Instant FIRST = Instant.parse("2026-11-26T03:00:00Z");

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
    long classId;
    long studentId;
    long lessonId;

    @BeforeEach
    void setUp() {
        clock.set(FIRST);
        data = new TestData(jdbc);
        academyId = data.academy("표시 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        classId = data.clazz(academyId, "L2-B1", "표시 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, TODAY, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(TODAY);
        for (int no = 1; no <= 5; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, ?, ?)",
                    lessonId,
                    no,
                    "뜻" + no,
                    "word" + no);
        }
    }

    @AfterEach
    void tearDown() {
        clock.reset();
    }

    @Test
    void 첫_저장이_빈_목록이면_전부_맞음으로_저장하고_graded() {
        long id = submissionRow(studentId, "self");

        MvcTestResult result = save(studentId, academyId, id, "[]");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$").isEqualTo(Map.of("score", 5, "total", 5));
        assertThat(wrongColumn(id)).containsExactly(false, false, false, false, false);
        assertThat(status(id)).isEqualTo("graded");
        assertThat(score(id)).isEqualTo(5);
        assertThat(gradedAt(id)).isEqualTo(LocalDateTime.of(2026, 11, 26, 3, 0));
        assertThat(history(id)).hasSize(1);
    }

    @Test
    void 첫_저장의_틀린_번호만_true이고_점수는_나머지() {
        long id = submissionRow(studentId, "self");

        MvcTestResult result = save(studentId, academyId, id, "[2, 5]");

        assertThat(result).bodyJson().extractingPath("$").isEqualTo(Map.of("score", 3, "total", 5));
        assertThat(wrongColumn(id)).containsExactly(false, true, false, false, true);
        assertThat(history(id)).containsExactly(Map.of("wrong_nos", "[2, 5]", "user_id", studentId));
    }

    @Test
    void 이력의_번호는_보낸_순서와_상관없이_오름차순() {
        long id = submissionRow(studentId, "self");

        save(studentId, academyId, id, "[5, 2]");

        assertThat(history(id)).containsExactly(Map.of("wrong_nos", "[2, 5]", "user_id", studentId));
    }

    @Test
    void 같은_목록_재전송은_순서가_달라도_이력과_채점_시각이_그대로() {
        long id = submissionRow(studentId, "self");
        save(studentId, academyId, id, "[2, 5]");
        clock.set(FIRST.plus(Duration.ofMinutes(3)));

        MvcTestResult again = save(studentId, academyId, id, "[5, 2]");

        assertThat(again).hasStatusOk();
        assertThat(again).bodyJson().extractingPath("$").isEqualTo(Map.of("score", 3, "total", 5));
        assertThat(history(id)).hasSize(1);
        assertThat(gradedAt(id)).isEqualTo(LocalDateTime.of(2026, 11, 26, 3, 0));
    }

    @Test
    void 목록을_바꾸면_칸과_점수가_바뀌고_이력이_늘고_채점_시각은_첫_저장() {
        long id = submissionRow(studentId, "self");
        save(studentId, academyId, id, "[2, 5]");
        clock.set(FIRST.plus(Duration.ofMinutes(3)));

        MvcTestResult changed = save(studentId, academyId, id, "[1]");

        assertThat(changed).bodyJson().extractingPath("$").isEqualTo(Map.of("score", 4, "total", 5));
        assertThat(wrongColumn(id)).containsExactly(true, false, false, false, false);
        assertThat(score(id)).isEqualTo(4);
        assertThat(history(id)).hasSize(2);
        assertThat(gradedAt(id)).isEqualTo(LocalDateTime.of(2026, 11, 26, 3, 0));
    }

    @Test
    void 그_제출에_없는_번호는_400_VALIDATION_wrongNos() {
        long id = submissionRow(studentId, "self");
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', 6, '뒤', 'later')",
                lessonId);

        for (String body : List.of("[0]", "[6]", "[-1]", "[3, 3]")) {
            MvcTestResult result = save(studentId, academyId, id, body);
            assertThat(result).as(body).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("wrongNos");
        }
        assertThat(history(id)).isEmpty();
        assertThat(status(id)).isEqualTo("confirming");
    }

    @Test
    void wrongNos가_없거나_null이거나_숫자가_아니면_400() {
        long id = submissionRow(studentId, "self");

        for (String body : List.of("{}", "{\"wrongNos\":null}", "{\"wrongNos\":[\"2\"]}", "{\"wrongNos\":[null]}")) {
            MvcTestResult result = put(studentId, academyId, id, body, true);
            assertThat(result).as(body).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
        }
    }

    @Test
    void ai_제출은_409이고_학원이_self여도_같다() {
        long id = submissionRow(studentId, "ai");

        assertProblem(save(studentId, academyId, id, "[]"), HttpStatus.CONFLICT, "NOT_SELF_GRADING");
        assertThat(status(id)).isEqualTo("pending");
    }

    @Test
    void self_제출은_학원이_ai로_바뀌어도_저장된다() {
        long id = submissionRow(studentId, "self");
        WordTestUploadTest.enableWordTest(jdbc, academyId);

        assertThat(save(studentId, academyId, id, "[1]")).hasStatusOk();
    }

    @Test
    void 정답만_보기_제출은_표시를_저장하지_않고_409() {
        long id = submissionRow(studentId, "view");

        assertProblem(save(studentId, academyId, id, "[]"), HttpStatus.CONFLICT, "NOT_SELF_GRADING");
        assertThat(status(id)).isEqualTo("submitted");
        assertThat(score(id)).isNull();
        assertThat(history(id)).isEmpty();
    }

    @Test
    void self_제출은_학원이_view로_바뀌어도_표시가_저장된다() {
        long id = submissionRow(studentId, "self");
        WordTestUploadTest.enableAnswerView(jdbc, academyId);

        assertThat(save(studentId, academyId, id, "[1]")).hasStatusOk();
        assertThat(status(id)).isEqualTo("graded");
    }

    @Test
    void 다른_학생_다른_학원_없는_제출은_404() {
        long id = submissionRow(studentId, "self");
        long classmate = data.student(academyId, "같은 반 학생");
        data.enroll(classId, classmate);
        long otherAcademy = data.academy("다른 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, otherAcademy);
        long stranger = data.student(otherAcademy, "다른 학원 학생");

        assertProblem(save(classmate, academyId, id, "[]"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(save(stranger, otherAcademy, id, "[]"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(save(studentId, academyId, id + 1000, "[]"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(status(id)).isEqualTo("confirming");
    }

    @Test
    void 기능이_꺼지면_404_FEATURE_DISABLED() {
        long id = submissionRow(studentId, "self");
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertProblem(save(studentId, academyId, id, "[]"), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
    }

    @Test
    void X_CSRF가_없으면_403() {
        long id = submissionRow(studentId, "self");

        assertThat(put(studentId, academyId, id, "{\"wrongNos\":[]}", false)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(status(id)).isEqualTo("confirming");
    }

    @Test
    void 칸이_없거나_total과_다르면_버그로_보고_500() {
        long noCells = submissionRow(studentId, "self");
        jdbc.update("delete from word_test_self_mark where submission_id = ?", noCells);
        jdbc.update("update word_test_submission set attempt_no = 2 where id = ?", noCells);
        long mismatch = submissionRow(studentId, "self");
        jdbc.update("update word_test_submission set total = 4 where id = ?", mismatch);

        for (long id : List.of(noCells, mismatch)) {
            assertThat(save(studentId, academyId, id, "[]"))
                    .as("저장 %d", id)
                    .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(mvc.get()
                            .uri("/api/v1/word-tests/submissions/" + id + "/answer-key")
                            .cookie(cookies.studentAccess(studentId, academyId))
                            .exchange())
                    .as("정답 %d", id)
                    .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(status(id)).isEqualTo("confirming");
        }
    }

    /** 제출 행(과 self면 B 문항마다 빈 칸) */
    private long submissionRow(long student, String gradingMode) {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', ?, ?, 5)",
                UUID.randomUUID().toString(),
                student,
                lessonId,
                switch (gradingMode) {
                    case "self" -> "confirming";
                    case "view" -> "submitted";
                    default -> "pending";
                },
                gradingMode);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);
        if (gradingMode.equals("self")) {
            jdbc.update(
                    "insert into word_test_self_mark (submission_id, item_id)"
                            + " select ?, id from word_test_item where lesson_id = ? and section = 'B'",
                    id,
                    lessonId);
        }
        return id;
    }

    private MvcTestResult save(long student, long academy, long submissionId, String wrongNos) {
        return put(student, academy, submissionId, "{\"wrongNos\":" + wrongNos + "}", true);
    }

    private MvcTestResult put(long student, long academy, long submissionId, String body, boolean withCsrf) {
        var request = mvc.put()
                .uri("/api/v1/word-tests/submissions/" + submissionId + "/self-marks")
                .cookie(cookies.studentAccess(student, academy), AuthCookieSupport.csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (withCsrf) {
            request = request.header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        }
        return request.exchange();
    }

    /** 문항 번호 순 wrong 칸 */
    private List<Boolean> wrongColumn(long submissionId) {
        return jdbc.queryForList(
                "select m.wrong from word_test_self_mark m join word_test_item i on i.id = m.item_id"
                        + " where m.submission_id = ? order by i.no",
                Boolean.class,
                submissionId);
    }

    private List<Map<String, Object>> history(long submissionId) {
        return jdbc.queryForList(
                "select cast(wrong_nos as char) as wrong_nos, user_id from word_test_self_mark_history"
                        + " where submission_id = ? order by id",
                submissionId);
    }

    private String status(long submissionId) {
        return jdbc.queryForObject("select status from word_test_submission where id = ?", String.class, submissionId);
    }

    private Integer score(long submissionId) {
        return jdbc.queryForObject("select score from word_test_submission where id = ?", Integer.class, submissionId);
    }

    private LocalDateTime gradedAt(long submissionId) {
        return jdbc.queryForObject(
                "select graded_at from word_test_submission where id = ?", LocalDateTime.class, submissionId);
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }
}
