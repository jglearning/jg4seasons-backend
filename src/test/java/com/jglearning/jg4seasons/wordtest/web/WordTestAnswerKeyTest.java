package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.infra.storage.MemoryPhotoStorage;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
 * GET /word-tests/submissions/{id}/answer-key(ADR 0052): 본인 스스로 채점 제출만, 제출 때 있던 문항의 정답·허용 답·hint. 판단은 학원 지금 설정이 아니라 제출 행.
 * 1회차 B 문항 3개(지어낸 것)
 */
@IntegrationTest
@Transactional
class WordTestAnswerKeyTest {

    static final String TODAY = "L2-B1-01";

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
    long classId;
    long studentId;
    long lessonId;

    @BeforeEach
    void setUp() {
        // 저장소는 컨텍스트 공용 빈 — 앞 클래스의 서명 기록(lastViewTtl)이 "서명하지 않음" 단언을 흔들지 않게
        photos.clear();
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("정답 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        classId = data.clazz(academyId, "L2-B1", "정답 반", TestData.uniqueAccessCode(), "active");
        studentId = student(classId, "김학생");
        data.session(classId, 1, TODAY, LocalDate.of(2026, 11, 26), "scheduled");
        lessonId = data.lessonId(TODAY);
        long first = item(1, "선물", "gift", "g");
        jdbc.update("insert into word_test_accepted_answer (item_id, text) values (?, 'present')", first);
        item(2, "빌리다", "borrow", null);
        item(3, "곧", "at once", "a... o...");
    }

    @AfterEach
    void tearDown() {
        clock.reset();
        photos.clear();
    }

    @Test
    void 본인_스스로_채점_제출이면_번호순_정답과_허용_답과_hint() {
        long id = submit(studentId, academyId);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.submissionId").isEqualTo((int) id);
        assertThat(result).bodyJson().extractingPath("$.section").isEqualTo("B");
        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0]")
                .isEqualTo(
                        Map.of("no", 1, "prompt", "선물", "answer", "gift", "accepted", List.of("present"), "hint", "g"));
        assertThat(result).bodyJson().extractingPath("$.items[1].hint").isNull();
        assertThat(result).bodyJson().extractingPath("$.items[1].accepted").isEqualTo(List.of());
        assertThat(result).bodyJson().extractingPath("$.items[2].answer").isEqualTo("at once");
    }

    @Test
    void 문항을_번호와_다른_순서로_넣어도_정답은_번호_순() {
        // C 영역 문항을 3 → 1 → 2 순으로 넣어 문항 id 순서와 번호 순서를 어긋나게 한다
        for (int no : new int[] {3, 1, 2}) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'C', ?, '보기', ?)",
                    lessonId,
                    no,
                    "c" + no);
        }
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'C', 1, 'k', 'confirming', 'self', 3)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);
        jdbc.update(
                "insert into word_test_self_mark (submission_id, item_id)"
                        + " select ?, id from word_test_item where lesson_id = ? and section = 'C'",
                id,
                lessonId);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
        assertThat(result).bodyJson().extractingPath("$.items[*].answer").isEqualTo(List.of("c1", "c2", "c3"));
    }

    @Test
    void 표시를_저장해_graded가_된_뒤에도_정답이_열린다() {
        long id = submissionRow("self");
        jdbc.update(
                "update word_test_self_mark set wrong = (item_id = (select min(item_id) from (select item_id from"
                        + " word_test_self_mark where submission_id = ?) t)) where submission_id = ?",
                id,
                id);
        jdbc.update("update word_test_submission set status = 'graded', score = 2 where id = ?", id);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
        // 결과 화면의 "표시 고치기"로 다시 들어와도 답안지를 본다
        assertThat(result).bodyJson().extractingPath("$.imageUrl").isEqualTo("https://photos.test/k?view");
    }

    @Test
    void 정답_조회는_내_답안지_사진_보기_주소를_준다() {
        long id = submissionRow("self");

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.imageUrl").isEqualTo("https://photos.test/k?view");
        assertThat(photos.lastViewTtl()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void 저장소가_보기_주소를_주지_않으면_imageUrl은_null() {
        long id = submissionRow("self");
        photos.viewUrls(false);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .hasPathSatisfying("$.imageUrl", v -> assertThat(v).isNull());
    }

    @Test
    void 사진_키가_없으면_imageUrl은_null() {
        // 제출 기록에 사진 키가 없는 경우(V12 image_key NULL 허용). 저장소에서만 지운 사진은 키가 남아 주소가 나온다
        long id = submissionRow("self");
        jdbc.update("update word_test_submission set image_key = null where id = ?", id);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .hasPathSatisfying("$.imageUrl", v -> assertThat(v).isNull());
        assertThat(photos.lastViewTtl()).isNull();
    }

    @Test
    void 남의_제출은_404이고_서명하지_않는다() {
        long id = submissionRow("self");
        long classmate = student(classId, "같은 반 학생");

        assertProblem(answerKey(classmate, academyId, id), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(photos.lastViewTtl()).isNull();
    }

    @Test
    void 제출_뒤_추가된_문항은_나오지_않는다() {
        long id = submit(studentId, academyId);
        item(4, "여행", "journey", "j");

        assertThat(answerKey(studentId, academyId, id))
                .bodyJson()
                .extractingPath("$.items[*].no")
                .isEqualTo(List.of(1, 2, 3));
    }

    @Test
    void 제출_뒤_학원이_ai로_바뀌어도_그_제출은_정답이_열린다() {
        // 제출 행은 SQL로: API로 내면 테스트 트랜잭션에 학원 엔티티가 남아 바꾼 설정이 안 보여 이 확인이 헛돈다
        long id = submissionRow("self");
        WordTestUploadTest.enableWordTest(jdbc, academyId);

        assertThat(answerKey(studentId, academyId, id)).hasStatusOk();
    }

    @Test
    void ai_제출은_409_NOT_SELF_GRADING() {
        WordTestUploadTest.enableWordTest(jdbc, academyId);
        long id = submit(studentId, academyId);

        assertProblem(answerKey(studentId, academyId, id), HttpStatus.CONFLICT, "NOT_SELF_GRADING");
        assertThat(photos.lastViewTtl()).isNull();
    }

    @Test
    void ai로_낸_제출은_학원이_self로_바뀌어도_409() {
        long id = submissionRow("ai");

        assertProblem(answerKey(studentId, academyId, id), HttpStatus.CONFLICT, "NOT_SELF_GRADING");
    }

    @Test
    void 정답만_보기_제출은_그_영역_문항의_정답과_사진_주소() {
        WordTestUploadTest.enableAnswerView(jdbc, academyId);
        long id = submit(studentId, academyId);
        // self로 들어가도 같은 정답·사진이 나와 구분되지 않는다 — 방식부터 고정
        assertThat(jdbc.queryForObject("select grading_mode from word_test_submission where id = ?", String.class, id))
                .isEqualTo("view");
        // 다른 회차·다른 영역 문항은 섞이지 않는다
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'A', 1, 'apple', '사과')",
                lessonId);
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', 9, '다른', 'other')",
                data.lessonId("L2-B1-02"));

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.submissionId").isEqualTo((int) id);
        assertThat(result).bodyJson().extractingPath("$.section").isEqualTo("B");
        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0]")
                .isEqualTo(
                        Map.of("no", 1, "prompt", "선물", "answer", "gift", "accepted", List.of("present"), "hint", "g"));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.imageUrl")
                .asString()
                .startsWith("https://photos.test/homework/");
    }

    @Test
    void self_제출은_학원이_view로_바뀌어도_제출_때_칸의_정답() {
        // 제출 행은 SQL로(API로 내면 트랜잭션에 남은 학원 엔티티 때문에 바꾼 설정이 안 보임)
        long id = submissionRow("self");
        WordTestUploadTest.enableAnswerView(jdbc, academyId);
        // 학원 설정으로 판단하면 view처럼 지금 문항(4번 포함)이 나온다
        item(4, "여행", "journey", "j");

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 2, 3));
    }

    @Test
    void 정답만_보기는_지금_문항_기준이고_total은_제출_때_그대로() {
        long id = submissionRow("view");
        item(4, "여행", "journey", "j");
        jdbc.update("delete from word_test_item where lesson_id = ? and section = 'B' and no = 2", lessonId);
        jdbc.update(
                "update word_test_item set answer = 'pear' where lesson_id = ? and section = 'B' and no = 3", lessonId);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).bodyJson().extractingPath("$.items[*].no").isEqualTo(List.of(1, 3, 4));
        assertThat(result).bodyJson().extractingPath("$.items[1].answer").isEqualTo("pear");
        assertThat(jdbc.queryForObject("select total from word_test_submission where id = ?", Integer.class, id))
                .isEqualTo(3);
    }

    @Test
    void 정답만_보기에서_문항이_모두_없어지면_빈_목록() {
        long id = submissionRow("view");
        jdbc.update(
                "delete from word_test_accepted_answer where item_id in"
                        + " (select id from word_test_item where lesson_id = ? and section = 'B')",
                lessonId);
        jdbc.update("delete from word_test_item where lesson_id = ? and section = 'B'", lessonId);

        MvcTestResult result = answerKey(studentId, academyId, id);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items").isEqualTo(List.of());
    }

    @Test
    void 정답만_보기_제출은_학원이_self로_돌아가도_정답이_열린다() {
        // 학원 설정은 지금 값(self). 제출 행의 방식으로 판단
        long id = submissionRow("view");

        assertThat(answerKey(studentId, academyId, id)).hasStatusOk();
    }

    @Test
    void 정답만_보기_남의_제출과_없는_id는_404이고_서명하지_않는다() {
        long id = submissionRow("view");
        long classmate = student(classId, "같은 반 학생");

        assertProblem(answerKey(classmate, academyId, id), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(answerKey(studentId, academyId, id + 1000), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(photos.lastViewTtl()).isNull();
    }

    /** 제출 행(과 self면 B 문항마다 빈 칸)을 SQL로. 학원 설정은 지금 값(self) 그대로 */
    private long submissionRow(String gradingMode) {
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', ?, ?, 3)",
                UUID.randomUUID().toString(),
                studentId,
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

    @Test
    void 다른_학생_다른_학원_없는_제출은_404() {
        long id = submit(studentId, academyId);
        long classmate = student(classId, "같은 반 학생");
        long otherAcademy = data.academy("다른 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, otherAcademy);
        long otherClass = data.clazz(otherAcademy, "L2-B1", "다른 반", TestData.uniqueAccessCode(), "active");
        long stranger = student(otherClass, "다른 학원 학생");

        assertProblem(answerKey(classmate, academyId, id), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(answerKey(stranger, otherAcademy, id), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(answerKey(studentId, academyId, id + 1000), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(photos.lastViewTtl()).isNull();
    }

    @Test
    void 기능이_꺼지면_404_FEATURE_DISABLED() {
        // 제출 API를 먼저 부르면 같은 테스트 트랜잭션에 학원 엔티티가 남아 바꾼 설정이 안 보인다 — 제출 행은 SQL로
        jdbc.update("update academy set settings = null where id = ?", academyId);
        jdbc.update(
                "insert into word_test_submission (client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, grading_mode, total) values (?, ?, ?, 'B', 1, 'k', 'confirming', 'self', 3)",
                UUID.randomUUID().toString(),
                studentId,
                lessonId);
        long id = jdbc.queryForObject("select last_insert_id()", Long.class);

        assertProblem(answerKey(studentId, academyId, id), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
    }

    private long student(long clazz, String name) {
        long id = data.student(academyId(clazz), name);
        data.enroll(clazz, id);
        return id;
    }

    private long academyId(long clazz) {
        return jdbc.queryForObject("select academy_id from `class` where id = ?", Long.class, clazz);
    }

    private long item(int no, String prompt, String answer, String hint) {
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer, hint) values (?, 'B', ?, ?, ?, ?)",
                lessonId,
                no,
                prompt,
                answer,
                hint);
        return jdbc.queryForObject("select last_insert_id()", Long.class);
    }

    private long submit(long student, long academy) {
        String key = "homework/" + academy + "/" + student + "/" + UUID.randomUUID() + ".jpg";
        photos.put(key, new byte[] {1, 2, 3}, "image/jpeg");
        MvcTestResult result = mvc.post()
                .uri("/api/v1/word-tests/submissions")
                .cookie(cookies.studentAccess(student, academy), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientSubmissionId\":\"" + UUID.randomUUID() + "\",\"lessonCode\":\"" + TODAY
                        + "\",\"section\":\"B\",\"imageKey\":\"" + key + "\"}")
                .exchange();
        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        return ((Number) assertThat(result).bodyJson().extractingPath("$.id").actual()).longValue();
    }

    private MvcTestResult answerKey(long student, long academy, long submissionId) {
        Cookie access = cookies.studentAccess(student, academy);
        return mvc.get()
                .uri("/api/v1/word-tests/submissions/" + submissionId + "/answer-key")
                .cookie(access)
                .exchange();
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }
}
