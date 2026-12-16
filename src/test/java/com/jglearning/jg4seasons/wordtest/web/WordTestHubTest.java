package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 단어시험 허브(ADR 0052): 회차의 영역 A~D 상태. 오늘 = 서울 2026-11-26. 1회차(11/26) 문항은 A·B만, 2회차(11/27)는 수업일 전. 제출 행은 SQL로 — 학원 설정을 바꾸지
 * 않고 방식을 섞기 위해(ai-mistakes #111)
 */
@IntegrationTest
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class WordTestHubTest {

    static final String CODE = "L2-B1-01";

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
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("허브 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        classId = data.clazz(academyId, "L2-B1", "허브 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, CODE, LocalDate.of(2026, 11, 26), "scheduled");
        data.session(classId, 2, "L2-B1-02", LocalDate.of(2026, 11, 27), "scheduled");
        lessonId = data.lessonId(CODE);
        for (String section : List.of("A", "B")) {
            for (int no = 1; no <= 3; no++) {
                jdbc.update(
                        "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, ?, ?, '뜻', 'w')",
                        lessonId,
                        section,
                        no);
            }
        }
    }

    @AfterEach
    void tearDown() {
        clock.reset();
    }

    @Test
    void 제출이_없으면_문항_있는_영역은_not_started_없는_영역은_unavailable() {
        MvcTestResult result = hub(CODE);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.sections[*].section").isEqualTo(List.of("A", "B", "C", "D"));
        assertStates(result, "not_started", "not_started", "unavailable", "unavailable");
        for (String field : List.of("gradingMode", "submissionId", "score", "total")) {
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.sections[*]." + field)
                    .isEqualTo(Arrays.asList(null, null, null, null));
        }
    }

    @Test
    void self_표시를_마치면_done과_점수_다시_찍으면_awaiting_mark로_점수_없음() {
        long first = submission("B", 1, "self", "graded", 2);

        MvcTestResult done = hub(CODE);
        assertStates(done, "not_started", "done", "unavailable", "unavailable");
        assertThat(done).bodyJson().extractingPath("$.sections[1].gradingMode").isEqualTo("self");
        assertThat(done).bodyJson().extractingPath("$.sections[1].submissionId").isEqualTo((int) first);
        assertThat(done).bodyJson().extractingPath("$.sections[1].score").isEqualTo(2);
        assertThat(done).bodyJson().extractingPath("$.sections[1].total").isEqualTo(3);

        long second = submission("B", 2, "self", "confirming", null);

        MvcTestResult again = hub(CODE);
        assertStates(again, "not_started", "awaiting_mark", "unavailable", "unavailable");
        assertThat(again)
                .bodyJson()
                .extractingPath("$.sections[1].submissionId")
                .isEqualTo((int) second);
        assertThat(again).bodyJson().extractingPath("$.sections[1].score").isNull();
        assertThat(again).bodyJson().extractingPath("$.sections[1].total").isNull();
    }

    @Test
    void ai_채점_중은_grading_실패는_retake() {
        submission("A", 1, "ai", "pending", null);
        submission("B", 1, "ai", "failed", null);

        MvcTestResult result = hub(CODE);

        assertStates(result, "grading", "retake", "unavailable", "unavailable");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sections[0].gradingMode")
                .isEqualTo("ai");
        assertThat(result).bodyJson().extractingPath("$.sections[0].score").isNull();
    }

    @Test
    void 방식이_섞여도_가장_최근_제출로() {
        submission("A", 1, "ai", "graded", 3);
        submission("A", 2, "self", "confirming", null);

        assertStates(hub(CODE), "awaiting_mark", "not_started", "unavailable", "unavailable");
    }

    @Test
    void 정답만_보기_제출은_submitted이고_점수_없음(CapturedOutput output) {
        long id = submission("B", 1, "view", "submitted", null);

        MvcTestResult result = hub(CODE);

        assertStates(result, "not_started", "submitted", "unavailable", "unavailable");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sections[1].gradingMode")
                .isEqualTo("view");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sections[1].submissionId")
                .isEqualTo((int) id);
        assertThat(result).bodyJson().extractingPath("$.sections[1].score").isNull();
        assertThat(result).bodyJson().extractingPath("$.sections[1].total").isNull();
        assertThat(output.getOut()).doesNotContain("허브 상태 표에 없는 조합");
    }

    @Test
    void 정답만_보기가_섞여도_가장_최근_제출로() {
        submission("A", 1, "ai", "graded", 3);
        submission("A", 2, "view", "submitted", null);
        submission("B", 1, "view", "submitted", null);
        submission("B", 2, "self", "confirming", null);

        assertStates(hub(CODE), "submitted", "awaiting_mark", "unavailable", "unavailable");
    }

    @Test
    void 정답만_보기_뒤에_다른_방식으로_내면_그_방식의_상태로() {
        submission("A", 1, "view", "submitted", null);
        submission("A", 2, "ai", "pending", null);
        submission("B", 1, "view", "submitted", null);
        submission("B", 2, "self", "graded", 2);

        assertStates(hub(CODE), "grading", "done", "unavailable", "unavailable");
    }

    @Test
    void 표에_없는_조합은_그_영역만_대체_상태와_ERROR_로그(CapturedOutput output) {
        submission("A", 1, "ai", "confirming", null);

        MvcTestResult result = hub(CODE);

        assertThat(result).hasStatusOk();
        assertStates(result, "grading", "not_started", "unavailable", "unavailable");
        assertErrorLine(output, "허브 상태 표에 없는 조합");
    }

    @Test
    void 점수_없는_graded는_그_영역만_retake와_ERROR_로그(CapturedOutput output) {
        submission("A", 1, "self", "graded", 2);
        submission("B", 1, "ai", "graded", null);

        MvcTestResult result = hub(CODE);

        assertThat(result).hasStatusOk();
        assertStates(result, "done", "retake", "unavailable", "unavailable");
        assertThat(result).bodyJson().extractingPath("$.sections[1].score").isNull();
        assertThat(result).bodyJson().extractingPath("$.sections[1].total").isNull();
        assertErrorLine(output, "점수 없는 채점 끝 제출");
    }

    @Test
    void 문항이_없어진_영역은_제출이_남아도_unavailable과_null() {
        submission("C", 1, "self", "graded", 1);

        MvcTestResult result = hub(CODE);

        assertStates(result, "not_started", "not_started", "unavailable", "unavailable");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sections[2].submissionId")
                .isNull();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sections[2].gradingMode")
                .isNull();
        assertThat(result).bodyJson().extractingPath("$.sections[2].score").isNull();
    }

    @Test
    void 같은_반_다른_학생의_제출은_보이지_않는다() {
        long other = data.student(academyId, "이학생");
        data.enroll(classId, other);
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'pending', 'ai', 3)",
                UUID.randomUUID().toString(),
                other,
                lessonId);

        assertStates(hub(CODE), "not_started", "not_started", "unavailable", "unavailable");
    }

    @Test
    void 회차_검사는_latest와_같다() {
        assertProblem(hub("L9-B9-99"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(hub("L2-B1-02"), HttpStatus.LOCKED, "LESSON_LOCKED");
        // 다른 학원 반 진도표에만 있는 회차. 소속까지 어긋나게 넣어(enrollment에는 학원 칸이 없다) 학원 조건이 막는지 본다
        long otherAcademy = data.academy("다른 허브 학원");
        long otherClass = data.clazz(otherAcademy, "L2-B2", "다른 반", TestData.uniqueAccessCode(), "active");
        data.session(otherClass, 1, "L2-B2-01", LocalDate.of(2026, 11, 20), "scheduled");
        data.enroll(otherClass, studentId);
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', 1, '뜻', 'w')",
                data.lessonId("L2-B2-01"));
        assertProblem(hub("L2-B2-01"), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void 기능_꺼짐과_허용_반_밖은_404() {
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},\"wordTest\":{\"classIds\":[-1]}}",
                academyId);
        assertProblem(hub(CODE), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");

        jdbc.update("update academy set settings = '{\"timezone\":\"Asia/Seoul\"}' where id = ?", academyId);
        assertProblem(hub(CODE), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
    }

    /** 그 문구가 든 줄이 ERROR 등급인가(다른 ERROR 줄과 섞이지 않게 줄 단위로) */
    private static void assertErrorLine(CapturedOutput output, String message) {
        assertThat(output.getOut().lines().filter(line -> line.contains(message)))
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line).contains("ERROR"));
    }

    private static void assertStates(MvcTestResult result, String... states) {
        assertThat(result).bodyJson().extractingPath("$.sections[*].state").isEqualTo(List.of(states));
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    private long submission(String section, int attempt, String mode, String status, Integer score) {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, score, total, graded_at) values (?, ?, ?, ?, ?, 'k', ?, ?, ?, 3, ?)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId,
                section,
                attempt,
                status,
                mode,
                score,
                "graded".equals(status) ? java.sql.Timestamp.from(Instant.parse("2026-11-26T03:00:00Z")) : null);
        return jdbc.queryForObject("select last_insert_id()", Long.class);
    }

    private MvcTestResult hub(String code) {
        return mvc.get()
                .uri("/api/v1/word-tests/lessons/" + code + "/hub")
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }
}
