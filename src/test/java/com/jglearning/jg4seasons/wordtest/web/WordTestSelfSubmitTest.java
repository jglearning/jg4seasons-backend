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
 * 스스로 채점 학원의 제출(ADR 0052): 채점 작업 없이 confirming, 그 영역 문항 전부로 빈 표시 칸. 학원 채점 방식을 제출 행에 복사. 오늘 = 서울 2026-11-26 12:00,
 * 1회차 B 문항 3개(지어낸 것)
 */
@IntegrationTest
@Transactional
class WordTestSelfSubmitTest {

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
        academyId = data.academy("스스로 채점 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        long classId = data.clazz(academyId, "L2-B1", "스스로 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, TODAY, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(TODAY);
        for (int no = 1; no <= 3; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, '뜻', 'word')",
                    lessonId,
                    no);
        }
        // 다른 영역 문항은 칸 행에 들어가지 않는다
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'A', 1, 'word', '뜻')",
                lessonId);
    }

    @AfterEach
    void tearDown() {
        clock.reset();
        photos.clear();
    }

    @Test
    void 채점_방식_설정이_없으면_작업_없이_confirming이고_영역_문항마다_빈_칸() {
        MvcTestResult result = submit(UUID.randomUUID().toString());

        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("confirming");
        long id = id(result);
        Map<String, Object> row =
                jdbc.queryForMap("select status, grading_mode, total from word_test_submission where id = ?", id);
        assertThat(row)
                .containsEntry("status", "confirming")
                .containsEntry("grading_mode", "self")
                .containsEntry("total", 3);
        assertThat(jdbc.queryForObject("select count(*) from grading_job where submission_id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForList(
                        "select i.no from word_test_self_mark m join word_test_item i on i.id = m.item_id"
                                + " where m.submission_id = ? and m.wrong is null order by i.no",
                        Integer.class,
                        id))
                .containsExactly(1, 2, 3);
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_self_mark where submission_id = ?", Integer.class, id))
                .isEqualTo(3);
    }

    @Test
    void 같은_clientSubmissionId를_다시_보내면_같은_제출이고_칸이_늘지_않는다() {
        String clientId = UUID.randomUUID().toString();
        long first = id(submit(clientId));

        MvcTestResult again = submit(clientId);

        assertThat(again).hasStatusOk();
        assertThat(id(again)).isEqualTo(first);
        assertThat(again).bodyJson().extractingPath("$.status").isEqualTo("confirming");
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_self_mark where submission_id = ?", Integer.class, first))
                .isEqualTo(3);
    }

    @Test
    void ai_학원은_지금처럼_pending과_작업이고_칸이_없다() {
        WordTestUploadTest.enableWordTest(jdbc, academyId);

        MvcTestResult result = submit(UUID.randomUUID().toString());

        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("pending");
        long id = id(result);
        assertThat(jdbc.queryForObject("select grading_mode from word_test_submission where id = ?", String.class, id))
                .isEqualTo("ai");
        assertThat(jdbc.queryForObject("select count(*) from grading_job where submission_id = ?", Integer.class, id))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_self_mark where submission_id = ?", Integer.class, id))
                .isZero();
    }

    @Test
    void 학원_설정을_명시한_self도_같다() {
        jdbc.update(
                "update academy set settings = '{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"self\"}}'"
                        + " where id = ?",
                academyId);

        MvcTestResult result = submit(UUID.randomUUID().toString());

        assertThat(jdbc.queryForObject(
                        "select grading_mode from word_test_submission where id = ?", String.class, id(result)))
                .isEqualTo("self");
    }

    @Test
    void 문항_없는_영역은_404이고_제출도_칸도_생기지_않는다() {
        MvcTestResult result = submit(UUID.randomUUID().toString(), "C");

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(jdbc.queryForObject(
                        "select count(*) from word_test_submission where student_id = ?", Integer.class, studentId))
                .isZero();
    }

    private static long id(MvcTestResult result) {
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
