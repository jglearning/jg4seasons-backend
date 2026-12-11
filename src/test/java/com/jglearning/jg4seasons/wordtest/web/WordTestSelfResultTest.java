package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스스로 채점 제출의 결과 조회(ADR 0052 "기존 조회", #123 리뷰 10): 학생 제출 조회·최근 제출·교사 상세의 문항별 결과는 학생 표시에서. 오늘 = 서울 2026-11-26 12:00,
 * 1회차 B 문항 3개, 학생이 2번만 틀렸다고 표시
 */
@IntegrationTest
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class WordTestSelfResultTest {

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
    long studentId;
    long teacherId;
    long lessonId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("스스로 결과 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        long classId = data.clazz(academyId, "L2-B1", "결과 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        teacherId = data.staff(academyId, "김교사", "teacher");
        data.enroll(classId, studentId);
        data.assignTeacher(classId, teacherId);
        data.session(classId, 1, CODE, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(CODE);
        // 번호와 다른 순서로 넣어 문항 id 순서와 번호 순서를 어긋나게 한다
        for (int no : new int[] {3, 1, 2}) {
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
    void 학생_제출_조회는_표시로_문항별_결과를_채운다() {
        long id = gradedSelf(2);

        MvcTestResult result = student("/api/v1/word-tests/submissions/" + id);

        assertThat(result).hasStatusOk();
        assertItems(result);
    }

    @Test
    void 학생_최근_제출도_같다() {
        gradedSelf(2);

        assertItems(student("/api/v1/word-tests/lessons/" + CODE + "/latest?section=B"));
    }

    @Test
    void 교사_상세도_같고_답안_수_불일치_WARN이_없다(CapturedOutput output) {
        long id = gradedSelf(2);

        MvcTestResult result = teacher(id);

        assertThat(result).hasStatusOk();
        assertItems(result);
        assertThat(result).bodyJson().extractingPath("$.gradingMode").isEqualTo("self");
        assertThat(output.getOut()).doesNotContain("답안 수가 문항과 다르다");
    }

    @Test
    void 학원_방식을_ai로_바꿔도_지난_self_제출은_표시로() {
        long id = gradedSelf(2);
        WordTestUploadTest.enableWordTest(jdbc, academyId);

        assertItems(student("/api/v1/word-tests/submissions/" + id));
        assertItems(teacher(id));
    }

    @Test
    void 표시_전_confirming은_items가_없다() {
        long id = selfSubmission();

        MvcTestResult result = student("/api/v1/word-tests/submissions/" + id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().doesNotHavePath("$.items");
    }

    @Test
    void graded인데_표시_전_칸이_남아_있으면_버그로_보고_500() {
        long id = gradedSelf(2);
        jdbc.update(
                "update word_test_self_mark set wrong = null where submission_id = ? and item_id ="
                        + " (select id from word_test_item where lesson_id = ? and section = 'B' and no = 1)",
                id,
                lessonId);

        assertThat(student("/api/v1/word-tests/submissions/" + id)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(teacher(id)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void 칸_수가_total과_다르면_버그로_보고_500() {
        long id = gradedSelf(2);
        jdbc.update("update word_test_submission set total = 4 where id = ?", id);

        assertThat(student("/api/v1/word-tests/submissions/" + id)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(teacher(id)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void 교사_상세의_표시_수정_횟수는_저장이_실제로_바뀐_횟수_빼기_1() {
        long id = selfSubmission();
        assertMarkEditCount(id, null); // 표시 전

        assertThat(save(id, "[2]")).hasStatusOk();
        assertMarkEditCount(id, 0); // 첫 저장

        assertThat(save(id, "[1, 3]")).hasStatusOk();
        assertMarkEditCount(id, 1); // 고침

        assertThat(save(id, "[3, 1]")).hasStatusOk();
        assertMarkEditCount(id, 1); // 같은 목록 재전송은 이력이 늘지 않는다
    }

    @Test
    void ai_제출은_표시_수정_횟수가_null() {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'pending', 'ai', 3)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);
        // 이력이 있어도 방식으로 null — 이력 0이라서 null인 것과 구분(#127 리뷰 9)
        history(id);
        history(id);

        assertMarkEditCount(id, null);
    }

    @Test
    void 표시를_마친_self_제출에_이력이_없으면_버그로_보고_500() {
        long id = gradedSelf(2);
        jdbc.update("delete from word_test_self_mark_history where submission_id = ?", id);

        assertThat(teacher(id)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private void history(long submissionId) {
        jdbc.update(
                "insert into word_test_self_mark_history (submission_id, wrong_nos, user_id, created_at, updated_at)"
                        + " values (?, '[]', ?, now(), now())",
                submissionId,
                studentId);
    }

    private void assertMarkEditCount(long id, Integer expected) {
        MvcTestResult result = teacher(id);
        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .hasPathSatisfying("$.markEditCount", value -> assertThat(value).isEqualTo(expected));
    }

    private MvcTestResult save(long id, String wrongNos) {
        return mvc.put()
                .uri("/api/v1/word-tests/submissions/" + id + "/self-marks")
                .cookie(cookies.studentAccess(studentId, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"wrongNos\":" + wrongNos + "}")
                .exchange();
    }

    /** 번호 순: 1 맞음, 2 틀림, 3 맞음. 사진 글자는 없어 "" */
    private static void assertItems(MvcTestResult result) {
        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[*].result")
                .isEqualTo(List.of("correct", "wrong", "correct"));
        assertThat(result).bodyJson().extractingPath("$.items[*].written").isEqualTo(List.of("", "", ""));
        assertThat(result).bodyJson().extractingPath("$.items[*].answer").isEqualTo(List.of("word1", "word2", "word3"));
        assertThat(result).bodyJson().extractingPath("$.items[*].prompt").isEqualTo(List.of("뜻1", "뜻2", "뜻3"));
    }

    /** 표시 전 self 제출(confirming, 칸 3개). 행은 SQL로 — 학원 설정을 바꾸는 테스트가 있어서(ai-mistakes #111) */
    private long selfSubmission() {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'confirming', 'self', 3)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);
        jdbc.update(
                "insert into word_test_self_mark (submission_id, item_id)"
                        + " select ?, id from word_test_item where lesson_id = ? and section = 'B'",
                id,
                lessonId);
        return id;
    }

    /** 표시를 마친 self 제출: wrongNo만 틀림 */
    private long gradedSelf(int wrongNo) {
        long id = selfSubmission();
        jdbc.update(
                "update word_test_self_mark m join word_test_item i on i.id = m.item_id set m.wrong = (i.no = ?)"
                        + " where m.submission_id = ?",
                wrongNo,
                id);
        jdbc.update(
                "update word_test_submission set status = 'graded', score = 2, graded_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-11-26T03:00:00Z")),
                id);
        history(id); // 첫 저장이 남기는 이력 한 행
        return id;
    }

    private MvcTestResult student(String uri) {
        return mvc.get()
                .uri(uri)
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }

    private MvcTestResult teacher(long id) {
        return mvc.get()
                .uri("/api/v1/teacher/word-tests/" + id)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();
    }
}
