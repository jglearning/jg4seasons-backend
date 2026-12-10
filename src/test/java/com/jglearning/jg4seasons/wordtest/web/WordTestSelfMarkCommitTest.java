package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 같은 제출에 틀린 번호 저장이 동시에 두 번(두 번 누름·재시도). 커밋돼야 겹치므로 @Transactional 없이 돌리고 끝에 지운다. 제출 행 잠금으로 줄을 세우고, 뒤 요청은 앞 요청이 커밋한
 * 칸을 읽어 "같음"으로 끝나야 한다(이력 1행)
 */
@IntegrationTest
class WordTestSelfMarkCommitTest {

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
    long submissionId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("동시 표시 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        classId = data.clazz(academyId, "L2-B1", "동시 표시 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "동시 학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, CODE, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(CODE);
        for (int no = 1; no <= 3; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, '뜻', 'word')",
                    lessonId,
                    no);
        }
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'confirming', 'self', 3)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId);
        submissionId =
                jdbc.queryForObject("select id from word_test_submission where student_id = ?", Long.class, studentId);
        jdbc.update(
                "insert into word_test_self_mark (submission_id, item_id)"
                        + " select ?, id from word_test_item where lesson_id = ? and section = 'B'",
                submissionId,
                lessonId);
    }

    @AfterEach
    void cleanUp() {
        clock.reset();
        jdbc.update("delete from word_test_self_mark_history where submission_id = ?", submissionId);
        jdbc.update("delete from word_test_self_mark where submission_id = ?", submissionId);
        jdbc.update("delete from word_test_submission where student_id = ?", studentId);
        jdbc.update("delete from word_test_item where lesson_id = ?", lessonId);
        jdbc.update("delete from class_session where class_id = ?", classId);
        jdbc.update("delete from enrollment where class_id = ?", classId);
        jdbc.update("delete from `class` where id = ?", classId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 같은_목록_동시_2건은_둘_다_200_같은_응답이고_이력은_1행() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String[]>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return save("[2]");
            }));
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        String[] first = futures.get(0).get();
        String[] second = futures.get(1).get();

        assertThat(first[0]).isEqualTo("200");
        assertThat(second[0]).isEqualTo("200");
        assertThat(first[1]).isEqualTo(second[1]);
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_self_mark_history where submission_id = ?",
                        Integer.class,
                        submissionId))
                .isEqualTo(1);
    }

    /** [상태, 본문] */
    private String[] save(String wrongNos) throws Exception {
        var result = mvc.put()
                .uri("/api/v1/word-tests/submissions/" + submissionId + "/self-marks")
                .cookie(cookies.studentAccess(studentId, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"wrongNos\":" + wrongNos + "}")
                .exchange();
        return new String[] {
            String.valueOf(result.getResponse().getStatus()),
            result.getResponse().getContentAsString()
        };
    }
}
