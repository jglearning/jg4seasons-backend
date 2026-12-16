package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.infra.storage.MemoryPhotoStorage;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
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
 * 정답만 보기 학원의 제출(ADR 0055): 채점 작업·표시 칸 없이 처음부터 submitted, 점수 없음. 오늘 = 서울 2026-11-26 12:00, 1회차 B 문항 3개(지어낸 것)
 */
@IntegrationTest
@Transactional
class WordTestViewSubmitTest {

    static final String TODAY = "L2-B1-01";
    static final String URL = "/api/v1/word-tests/submissions";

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
    long studentId;
    long lessonId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("정답 보기 학원");
        WordTestUploadTest.enableAnswerView(jdbc, academyId);
        long classId = data.clazz(academyId, "L2-B1", "정답 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "이학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, TODAY, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(TODAY);
        for (int no = 1; no <= 3; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, '사과', 'apple')",
                    lessonId,
                    no);
        }
    }

    @AfterEach
    void tearDown() {
        clock.reset();
        photos.clear();
    }

    @Test
    void 정답만_보기_제출은_작업과_표시_칸_없이_submitted() {
        MvcTestResult result = submit(UUID.randomUUID().toString());

        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("submitted");
        long id = id(result);
        Map<String, Object> row = jdbc.queryForMap(
                "select status, grading_mode, total, score, graded_at from word_test_submission where id = ?", id);
        assertThat(row)
                .containsEntry("status", "submitted")
                .containsEntry("grading_mode", "view")
                .containsEntry("total", 3)
                .containsEntry("score", null)
                .containsEntry("graded_at", null);
        assertThat(jdbc.queryForObject("select count(*) from grading_job where submission_id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_self_mark where submission_id = ?", Integer.class, id))
                .isZero();
    }

    @Test
    void 정답만_보기_같은_client_id는_같은_제출() {
        String clientId = UUID.randomUUID().toString();
        long first = id(submit(clientId));

        MvcTestResult again = submit(clientId);

        assertThat(again).hasStatusOk();
        assertThat(id(again)).isEqualTo(first);
        assertThat(again).bodyJson().extractingPath("$.status").isEqualTo("submitted");
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_submission where student_id = ?", Integer.class, studentId))
                .isEqualTo(1);
    }

    @Test
    void 정답만_보기_다시_찍기는_새_시도이고_하루_3번() {
        for (int attempt = 1; attempt <= 3; attempt++) {
            long id = id(submit(UUID.randomUUID().toString()));
            assertThat(jdbc.queryForObject(
                            "select attempt_no from word_test_submission where id = ?", Integer.class, id))
                    .isEqualTo(attempt);
        }

        MvcTestResult fourth = submit(UUID.randomUUID().toString());

        assertThat(fourth).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(fourth).bodyJson().extractingPath("$.code").isEqualTo("DAILY_LIMIT");
    }

    @Test
    void 문항_없는_영역은_404이고_제출이_생기지_않는다() {
        MvcTestResult result = submit(UUID.randomUUID().toString(), "C");

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_submission where student_id = ?", Integer.class, studentId))
                .isZero();
    }

    static long id(MvcTestResult result) {
        return ((Number) assertThat(result).bodyJson().extractingPath("$.id").actual()).longValue();
    }

    private MvcTestResult submit(String clientId) {
        return submit(clientId, "B");
    }

    private MvcTestResult submit(String clientId, String section) {
        String key = "homework/" + academyId + "/" + studentId + "/" + UUID.randomUUID() + ".jpg";
        photos.put(key, new byte[] {1, 2, 3}, "image/jpeg");
        return mvc.post()
                .uri(URL)
                .cookie(student(), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientSubmissionId\":\"" + clientId + "\",\"lessonCode\":\"" + TODAY + "\",\"section\":\""
                        + section + "\",\"imageKey\":\"" + key + "\"}")
                .exchange();
    }

    private Cookie student() {
        return cookies.studentAccess(studentId, academyId);
    }
}
