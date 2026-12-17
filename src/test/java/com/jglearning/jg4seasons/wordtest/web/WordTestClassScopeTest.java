package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.infra.storage.MemoryPhotoStorage;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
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
 * 허용 반(ADR 0052 settings.wordTest.classIds): 허용 밖 반 학생은 학생 단어시험 경로 전부 404 FEATURE_DISABLED, 교사 경로는 적용하지 않음. 오늘 = 서울
 * 2026-11-26 12:00, 같은 학원 두 반(허용 반·옆 반), 1회차 B 문항 3개
 */
@IntegrationTest
@Transactional
class WordTestClassScopeTest {

    static final String CODE = "L2-B1-01";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    MemoryPhotoStorage photos;

    TestData data;
    long academyId;
    long allowedClass;
    long otherClass;
    long allowed;
    long outside;
    long lessonId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("허용 반 학원");
        allowedClass = data.clazz(academyId, "L2-B1", "동의 반", TestData.uniqueAccessCode(), "active");
        otherClass = data.clazz(academyId, "L2-B1", "옆 반", TestData.uniqueAccessCode(), "active");
        allowed = data.student(academyId, "허용 학생");
        outside = data.student(academyId, "옆 반 학생");
        data.enroll(allowedClass, allowed);
        data.enroll(otherClass, outside);
        data.session(allowedClass, 1, CODE, LocalDate.of(2026, 11, 26), "scheduled");
        data.session(otherClass, 1, CODE, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(CODE);
        for (int no = 1; no <= 3; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, '뜻', 'word')",
                    lessonId,
                    no);
        }
        classIds("[" + allowedClass + "]");
    }

    @AfterEach
    void tearDown() {
        clock.reset();
        photos.clear();
    }

    @Test
    void 허용_밖_반_학생은_학생_경로_여섯_개가_모두_404() {
        long submission = selfSubmission(outside);

        assertAllDisabled(outside, submission);
    }

    @Test
    void 허용_반_학생은_같은_경로를_쓴다() {
        long submission = selfSubmission(allowed);

        assertThat(upload(allowed)).hasStatusOk();
        assertThat(submit(allowed)).hasStatus(HttpStatus.ACCEPTED);
        assertThat(get(allowed, "/api/v1/word-tests/submissions/" + submission)).hasStatusOk();
        assertThat(get(allowed, "/api/v1/word-tests/lessons/" + CODE + "/latest?section=B"))
                .hasStatusOk();
        assertThat(get(allowed, "/api/v1/word-tests/submissions/" + submission + "/answer-key"))
                .hasStatusOk();
        assertThat(saveMarks(allowed, submission)).hasStatusOk();
    }

    @Test
    void 빈_배열이면_허용_반_학생도_404() {
        long submission = selfSubmission(allowed);
        classIds("[]");

        assertAllDisabled(allowed, submission);
    }

    @Test
    void 허용_반에서_낸_제출도_허용_밖_반으로_옮기면_조회할_수_없다() {
        long submission = selfSubmission(allowed);
        data.leave(allowedClass, allowed);
        data.enroll(otherClass, allowed);

        assertDisabled(get(allowed, "/api/v1/word-tests/submissions/" + submission));
    }

    @Test
    void 허용_설정이_없으면_학원_전체() {
        long submission = selfSubmission(outside);
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true}}'"
                        + " where id = ?",
                academyId);

        assertThat(get(outside, "/api/v1/word-tests/submissions/" + submission)).hasStatusOk();
    }

    @Test
    void 허용_설정이_없으면_반에서_뺀_학생도_제출을_조회한다() {
        // 학원 전체 허용에서는 반을 보지 않는다 — "거른 반이 없으면 거부"는 허용 반 목록이 있을 때만(#133)
        long submission = selfSubmission(outside);
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true}}'"
                        + " where id = ?",
                academyId);
        data.leave(otherClass, outside);

        assertThat(get(outside, "/api/v1/word-tests/submissions/" + submission)).hasStatusOk();
    }

    @Test
    void 교사_경로는_허용_반을_보지_않는다() {
        long submission = selfSubmission(outside);
        long teacher = data.staff(academyId, "옆 반 교사", "teacher");
        data.assignTeacher(otherClass, teacher);
        Cookie access = cookies.access(teacher, UserRole.TEACHER, academyId);

        assertThat(mvc.get()
                        .uri("/api/v1/teacher/classes/" + otherClass + "/word-tests?lessonCode=" + CODE + "&section=B")
                        .cookie(access)
                        .exchange())
                .hasStatusOk();
        assertThat(mvc.get()
                        .uri("/api/v1/teacher/word-tests/" + submission)
                        .cookie(access)
                        .exchange())
                .hasStatusOk();
    }

    private void assertAllDisabled(long student, long submission) {
        List<Function<Long, MvcTestResult>> calls = List.of(
                this::upload,
                this::submit,
                s -> get(s, "/api/v1/word-tests/submissions/" + submission),
                s -> get(s, "/api/v1/word-tests/lessons/" + CODE + "/latest?section=B"),
                s -> get(s, "/api/v1/word-tests/submissions/" + submission + "/answer-key"),
                s -> saveMarks(s, submission));
        for (Function<Long, MvcTestResult> call : calls) {
            assertDisabled(call.apply(student));
        }
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_submission where student_id = ?", Integer.class, student))
                .isEqualTo(1);
    }

    private static void assertDisabled(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("FEATURE_DISABLED");
    }

    private void classIds(String json) {
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},\"wordTest\":{\"classIds\":" + json
                        + "}}",
                academyId);
    }

    /** 스스로 채점 제출 하나(confirming, 칸 3개) — 학생 경로를 거치지 않고 SQL로 */
    private long selfSubmission(long student) {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'confirming', 'self', 3)",
                UUID.randomUUID().toString(),
                student,
                lessonId);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);
        jdbc.update(
                "insert into word_test_self_mark (submission_id, item_id)"
                        + " select ?, id from word_test_item where lesson_id = ? and section = 'B'",
                id,
                lessonId);
        return id;
    }

    private MvcTestResult upload(long student) {
        return mvc.post()
                .uri("/api/v1/word-tests/uploads")
                .cookie(access(student), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lessonCode\":\"" + CODE + "\",\"contentType\":\"image/jpeg\",\"size\":1000}")
                .exchange();
    }

    private MvcTestResult submit(long student) {
        String key = "homework/" + academyId + "/" + student + "/" + UUID.randomUUID() + ".jpg";
        photos.put(key, new byte[] {1, 2, 3}, "image/jpeg");
        return mvc.post()
                .uri("/api/v1/word-tests/submissions")
                .cookie(access(student), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientSubmissionId\":\"" + UUID.randomUUID() + "\",\"lessonCode\":\"" + CODE
                        + "\",\"section\":\"B\",\"imageKey\":\"" + key + "\"}")
                .exchange();
    }

    private MvcTestResult saveMarks(long student, long submission) {
        return mvc.put()
                .uri("/api/v1/word-tests/submissions/" + submission + "/self-marks")
                .cookie(access(student), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"wrongNos\":[]}")
                .exchange();
    }

    private MvcTestResult get(long student, String uri) {
        return mvc.get().uri(uri).cookie(access(student)).exchange();
    }

    private Cookie access(long student) {
        return cookies.studentAccess(student, academyId);
    }
}
