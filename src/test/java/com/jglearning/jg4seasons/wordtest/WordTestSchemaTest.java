package com.jglearning.jg4seasons.wordtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import com.jglearning.jg4seasons.wordtest.grading.UnsureReason;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** V12 단어시험 표의 DB 제약: 값 목록(CHECK, 대소문자 구분)과 겹침 금지(UNIQUE). 문항은 지어낸 것 */
@IntegrationTest
@Transactional
class WordTestSchemaTest {

    static final String LESSON = "L1-B1-01";

    @Autowired
    JdbcTemplate jdbc;

    TestData data;
    long lessonId;
    long studentId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        lessonId = data.lessonId(LESSON);
        studentId = data.student(data.academy("시험 학원"), "학생");
    }

    @Test
    void 문항은_회차_영역_번호가_겹치면_거부한다() {
        item("B", 1);
        item("A", 1);

        violates(() -> item("B", 1), "uk_word_test_item_lesson_section_no");
    }

    @Test
    void 모르는_영역과_소문자_영역은_거부한다() {
        violates(() -> item("E", 1), "ck_word_test_item_section");
        violates(() -> item("b", 1), "ck_word_test_item_section");
    }

    @Test
    void 허용_답은_문항마다_겹치지_않는다() {
        long item = item("B", 1);
        accepted(item, "judgement");

        violates(() -> accepted(item, "judgement"), "uk_word_test_accepted_answer_item_text");
    }

    @Test
    void 제출_상태는_일곱_값만_받는다() {
        int attempt = 1;
        for (String status : new String[] {"pending", "grading", "confirming", "graded", "rejected", "failed"}) {
            submission("B", attempt++, status);
        }
        // submitted는 정답만 보기(view)와만 짝(V24)
        submission("B", attempt++, "submitted", "view");

        violates(() -> submission("B", 8, "done"), "ck_word_test_submission_status");
        violates(() -> submission("B", 9, "GRADED"), "ck_word_test_submission_status");
        // 대문자는 상태 CHECK 하나에만 걸리게 ai로(view면 짝 CHECK에도 걸려 어느 이름이 나올지 정해지지 않음)
        violates(() -> submission("B", 10, "SUBMITTED", "ai"), "ck_word_test_submission_status");
    }

    @Test
    void 제출_기본값은_학생_수정_0과_이의_없음이다() {
        long id = submission("B", 1, "pending");

        assertThat(jdbc.queryForMap(
                        "select student_edit_count, disputed, score, graded_at from word_test_submission where id = ?",
                        id))
                .containsEntry("student_edit_count", 0)
                .containsEntry("disputed", false)
                .containsEntry("score", null)
                .containsEntry("graded_at", null);
    }

    @Test
    void 같은_학생_회차_영역의_같은_시도_번호는_거부한다() {
        submission("B", 1, "pending");
        submission("A", 1, "pending");

        violates(() -> submission("B", 1, "pending"), "uk_word_test_submission_attempt");
    }

    @Test
    void 같은_client_submission_id는_거부한다() {
        String clientId = UUID.randomUUID().toString();
        submission(clientId, "B", 1, "pending");

        violates(() -> submission(clientId, "B", 2, "pending"), "uk_word_test_submission_client");
    }

    @Test
    void 답안은_제출당_문항_하나이고_결과와_사유는_정한_값만() {
        long submission = submission("B", 1, "graded");
        long first = item("B", 1);
        long second = item("B", 2);
        answer(submission, first, "correct", null);
        answer(submission, second, "unclear", "unreadable");

        violates(() -> answer(submission, first, "wrong", null), "uk_word_test_answer_submission_item");
        long third = item("B", 3);
        violates(() -> answer(submission, third, "maybe", null), "ck_word_test_answer_result");
        violates(() -> answer(submission, third, "wrong", "guess"), "ck_word_test_answer_unsure");
        violates(() -> answer(submission, third, "CORRECT", null), "ck_word_test_answer_result");
        // 판정 규칙(코드의 Judgement와 같음): unclear는 이유 필수, unreadable은 unclear와만
        violates(() -> answer(submission, third, "unclear", null), "ck_word_test_answer_unclear_reason");
        violates(() -> answer(submission, third, "wrong", "unreadable"), "ck_word_test_answer_unreadable");
    }

    @Test
    void 허용_답과_다름은_unclear와만_저장된다() {
        // V22(ADR 0053): 뜻 쓰기 허용 답 밖. 코드의 Judgement와 같은 짝
        long submission = submission("A", 1, "graded");
        long first = item("A", 1);
        answer(submission, first, "unclear", "meaning_unmatched");

        long second = item("A", 2);
        for (String result : new String[] {"correct", "wrong", "blank"}) {
            violates(
                    () -> answer(submission, second, result, "meaning_unmatched"),
                    "ck_word_test_answer_meaning_unmatched");
        }
        violates(() -> answer(submission, second, "unclear", "meaning_mismatch"), "ck_word_test_answer_unsure");
    }

    @Test
    void 교사_정정_결과도_정한_값만() {
        long submission = submission("B", 1, "graded");
        long item = item("B", 1);
        long answer = answer(submission, item, "wrong", null);

        jdbc.update("update word_test_answer set teacher_result = 'correct' where id = ?", answer);
        violates(
                () -> jdbc.update("update word_test_answer set teacher_result = 'ok' where id = ?", answer),
                "ck_word_test_answer_teacher_result");
        // 교사 정정은 판정을 내리는 것이라 unclear가 없다
        violates(
                () -> jdbc.update("update word_test_answer set teacher_result = 'unclear' where id = ?", answer),
                "ck_word_test_answer_teacher_result");
    }

    @Test
    void 자바_값_목록은_모두_CHECK를_통과한다() {
        // wordtest.grading의 dbValue()가 V12 CHECK 목록과 어긋나면 다음 PR의 저장에서 처음 터진다 — 여기서 미리 대 본다
        int attempt = 1;
        for (SubmissionStatus status : SubmissionStatus.values()) {
            // 상태마다 짝이 맞는 방식으로(V21 self는 confirming·graded만, V24 submitted는 view만)
            String mode = switch (status) {
                case SUBMITTED -> "view";
                case CONFIRMING -> "self";
                case PENDING, GRADING, GRADED, REJECTED, FAILED -> "ai";
            };
            submission("B", attempt++, status.dbValue(), mode);
        }
        for (WordTestGrading mode : WordTestGrading.values()) {
            String status = switch (mode) {
                case SELF -> "graded";
                case AI -> "pending";
                case VIEW -> "submitted";
            };
            submission("C", attempt++, status, mode.value());
        }
        long submission = submission("B", attempt, "graded");
        int no = 1;
        for (Section section : Section.values()) {
            item(section.dbValue(), 1);
            submission(section.dbValue(), 100, "pending");
        }
        for (AnswerResult result : AnswerResult.values()) {
            // unclear는 이유가 있어야 한다(ck_word_test_answer_unclear_reason)
            String reason = result == AnswerResult.UNCLEAR ? UnsureReason.UNREADABLE.dbValue() : null;
            long answer = answer(submission, item("B", ++no), result.dbValue(), reason);
            if (result != AnswerResult.UNCLEAR) {
                jdbc.update("update word_test_answer set teacher_result = ? where id = ?", result.dbValue(), answer);
            }
        }
        for (UnsureReason reason : UnsureReason.values()) {
            // unreadable·meaning_unmatched는 unclear와만(V14·V22), 나머지 짝은 2단계에서 정한다
            boolean unclearOnly = reason == UnsureReason.UNREADABLE || reason == UnsureReason.MEANING_UNMATCHED;
            answer(submission, item("B", ++no), unclearOnly ? "unclear" : "wrong", reason.dbValue());
        }
    }

    @Test
    void 제출_영역과_번호_시도는_범위를_지킨다() {
        violates(() -> submission("E", 1, "pending"), "ck_word_test_submission_section");
        violates(() -> submission("B", 0, "pending"), "ck_word_test_submission_attempt");
        violates(() -> item("B", 0), "ck_word_test_item_no");
    }

    @Test
    void 작업은_제출당_하나이고_상태는_넷() {
        long submission = submission("B", 1, "pending");
        long job = job(submission, "queued");
        for (String status : new String[] {"running", "done", "dead"}) {
            jdbc.update("update grading_job set status = ? where id = ?", status, job);
        }
        assertThat(jdbc.queryForObject("select attempts from grading_job where id = ?", Integer.class, job))
                .isZero();

        violates(() -> job(submission, "queued"), "uk_grading_job_submission");
        long other = submission("B", 2, "pending");
        violates(() -> job(other, "failed"), "ck_grading_job_status");
    }

    @Test
    void 채점_방식은_self_ai_view만_받고_빠뜨리면_거부한다() {
        submission("B", 1, "confirming", "self");
        submission("B", 2, "pending", "ai");
        submission("B", 6, "submitted", "view");

        // 칸 길이(4) 안의 모르는 값 — 더 길면 CHECK 전에 길이 초과로 거부된다
        violates(() -> submission("B", 3, "pending", "none"), "ck_word_test_submission_grading_mode");
        violates(() -> submission("B", 4, "pending", "AI"), "ck_word_test_submission_grading_mode");
        violates(() -> submission("B", 7, "pending", "VIEW"), "ck_word_test_submission_grading_mode");
        // 기본값이 없다: 값을 빠뜨린 INSERT가 조용히 ai가 되지 않는다(ADR 0052)
        assertThatThrownBy(() -> jdbc.update(
                        "insert into word_test_submission (client_submission_id, student_id, lesson_id, section,"
                                + " attempt_no, image_key, status, total) values (?, ?, ?, 'B', 5, 'k', 'pending', 1)",
                        UUID.randomUUID().toString(),
                        studentId,
                        lessonId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("grading_mode");
    }

    @Test
    void 스스로_채점_제출은_confirming과_graded만() {
        submission("B", 1, "confirming", "self");
        submission("B", 2, "graded", "self");
        submission("B", 3, "grading", "ai");
        for (String status : List.of("pending", "grading", "failed", "rejected")) {
            violates(() -> submission("C", 1, status, "self"), "ck_word_test_submission_self_status");
        }
    }

    @Test
    void 정답만_보기_제출은_submitted만() {
        submission("B", 1, "submitted", "view");
        for (String status : List.of("pending", "grading", "confirming", "graded", "rejected", "failed")) {
            violates(() -> submission("C", 1, status, "view"), "ck_word_test_submission_view_status");
        }
    }

    @Test
    void submitted는_정답만_보기에서만() {
        // self는 V21 제약(confirming·graded만)이 먼저 막는다 — 새 짝 제약은 ai 쪽을 막는 것이 핵심
        violates(() -> submission("B", 1, "submitted", "self"), "ck_word_test_submission_self_status");
        violates(() -> submission("B", 2, "submitted", "ai"), "ck_word_test_submission_submitted_mode");
    }

    @Test
    void 학생_표시는_제출당_문항_하나() {
        long submission = submission("B", 1, "confirming", "self");
        long item = item("B", 1);
        jdbc.update("insert into word_test_self_mark (submission_id, item_id) values (?, ?)", submission, item);

        assertThat(jdbc.queryForObject(
                        "select wrong from word_test_self_mark where submission_id = ?", Boolean.class, submission))
                .isNull();
        violates(
                () -> jdbc.update(
                        "insert into word_test_self_mark (submission_id, item_id, wrong) values (?, ?, true)",
                        submission,
                        item),
                "uk_word_test_self_mark_submission_item");
    }

    @Test
    void 표시_이력은_틀린_번호_JSON과_저장한_사람() {
        long submission = submission("B", 1, "graded", "self");
        jdbc.update(
                "insert into word_test_self_mark_history (submission_id, wrong_nos, user_id) values (?, '[2, 5]', ?)",
                submission,
                studentId);

        assertThatThrownBy(() -> jdbc.update(
                        "insert into word_test_self_mark_history (submission_id, wrong_nos, user_id)"
                                + " values (?, 'not json', ?)",
                        submission,
                        studentId))
                .isInstanceOf(DataAccessException.class);
    }

    /** MySQL CHECK 위반(3819)은 Spring이 분류하지 않아(UncategorizedSQLException) UNIQUE와 함께 제약 이름으로 확인 */
    private static void violates(ThrowingCallable insert, String constraint) {
        assertThatThrownBy(insert).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }

    private long job(long submissionId, String status) {
        jdbc.update(
                "insert into grading_job (submission_id, status, run_after) values (?, ?, now(3))",
                submissionId,
                status);
        return lastId();
    }

    private long item(String section, int no) {
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, ?, ?, '보기 뜻', 'sample')",
                lessonId,
                section,
                no);
        return lastId();
    }

    private void accepted(long itemId, String text) {
        jdbc.update("insert into word_test_accepted_answer (item_id, text) values (?, ?)", itemId, text);
    }

    private long submission(String section, int attempt, String status) {
        return submission(UUID.randomUUID().toString(), section, attempt, status);
    }

    private long submission(String clientId, String section, int attempt, String status) {
        return submission(clientId, section, attempt, status, "ai");
    }

    private long submission(String section, int attempt, String status, String gradingMode) {
        return submission(UUID.randomUUID().toString(), section, attempt, status, gradingMode);
    }

    private long submission(String clientId, String section, int attempt, String status, String gradingMode) {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, total, grading_mode) values (?, ?, ?, ?, ?, 'homework/1/1/x.jpg', ?, 48, ?)",
                clientId,
                studentId,
                lessonId,
                section,
                attempt,
                status,
                gradingMode);
        return lastId();
    }

    private long answer(long submissionId, long itemId, String result, String unsureReason) {
        jdbc.update(
                "insert into word_test_answer (submission_id, item_id, recognized_text, unsure_reason, result)"
                        + " values (?, ?, 'sample', ?, ?)",
                submissionId,
                itemId,
                unsureReason,
                result);
        return lastId();
    }

    private long lastId() {
        return jdbc.queryForObject("select last_insert_id()", Long.class);
    }
}
