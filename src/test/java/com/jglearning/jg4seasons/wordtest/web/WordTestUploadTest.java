package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.infra.storage.MemoryPhotoStorage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
 * D-1 POST /word-tests/uploads — 단어시험 사진 업로드 주소. 검사 순서: 로그인 → 본문 검증 → 학생 → 학원 켜짐 → 회차 → 열림 → 형식 → 크기 → 학생 하루 발급 한도. 오늘 = 서울 2026-11-26, 반은 L2-B1, 1회차 오늘·2회차
 * 내일. 사진 저장소는 테스트 메모리 구현
 */
@IntegrationTest
@Transactional
class WordTestUploadTest {

    static final String TODAY = "L2-B1-01";
    static final String TOMORROW = "L2-B1-02";
    static final Instant NOON = Instant.parse("2026-11-26T03:00:00Z");
    static final String URL = "/api/v1/word-tests/uploads";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    EntityManager entityManager;

    @Autowired
    MemoryPhotoStorage photos;

    @Autowired
    MeterRegistry meters;

    TestData data;
    long academyId;
    long studentId;
    long classId;

    @BeforeEach
    void setUp() {
        clock.set(NOON);
        data = new TestData(jdbc);
        academyId = data.academy("단어시험 학원");
        enableWordTest(academyId);
        classId = data.clazz(academyId, "L2-B1", "겨울 그린 A반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, TODAY, LocalDate.of(2026, 11, 26), "scheduled");
        data.session(classId, 2, TOMORROW, LocalDate.of(2026, 11, 27), "scheduled");
    }

    @AfterEach
    void resetClock() {
        clock.reset();
        photos.clear();
    }

    @Test
    void 열린_회차면_업로드_주소와_내_경로의_키를_준다() {
        MvcTestResult result = upload(student(), TODAY, "image/jpeg");

        assertThat(result).hasStatusOk();
        var json = assertThat(result).bodyJson();
        json.extractingPath("$.imageKey")
                .asString()
                .matches("^homework/" + academyId + "/" + studentId
                        + "/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg$");
        json.extractingPath("$.uploadUrl").asString().startsWith("https://photos.test/homework/");
        json.extractingPath("$.headers['Content-Type']").isEqualTo("image/jpeg");
        json.extractingPath("$.expiresAt").isEqualTo("2026-11-26T03:05:00Z");
    }

    @Test
    void PNG면_png_키() {
        MvcTestResult result = upload(student(), TODAY, "image/png");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.imageKey").asString().endsWith(".png");
    }

    @Test
    void JPEG_PNG가_아니면_400_INVALID_IMAGE() {
        assertProblem(upload(student(), TODAY, "image/heic"), HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
        assertProblem(upload(student(), TODAY, "IMAGE/JPEG"), HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
    }

    @Test
    void 기능이_꺼진_학원은_404_FEATURE_DISABLED() {
        jdbc.update("update academy set settings = '{\"timezone\":\"Asia/Seoul\"}' where id = ?", academyId);

        MvcTestResult result = upload(student(), TODAY, "image/jpeg");
        assertProblem(result, HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
        // code를 공통으로 옮긴 뒤에도 화면 문구(detail ?? title)는 그대로
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("단어시험을 쓸 수 없는 학원이에요");
    }

    @Test
    void 없는_회차는_404_NOT_FOUND() {
        assertProblem(upload(student(), "L2-B1-99", "image/jpeg"), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void 수업일_전_회차는_423_LESSON_LOCKED() {
        assertProblem(upload(student(), TOMORROW, "image/jpeg"), HttpStatus.LOCKED, "LESSON_LOCKED");
    }

    @Test
    void 로그인하지_않으면_401이고_기능_꺼짐보다_먼저() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertThat(mvc.post()
                        .uri(URL)
                        .cookie(AuthCookieSupport.csrf())
                        .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(TODAY, "image/jpeg"))
                        .exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void 정지된_학원_학생은_401이고_기능_꺼짐보다_먼저() {
        jdbc.update("update academy set status = 'suspended', settings = null where id = ?", academyId);

        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void 교사는_403() {
        long teacher = data.staff(academyId, "교사", "teacher");

        assertThat(upload(cookies.access(teacher, UserRole.TEACHER, academyId), TODAY, "image/jpeg"))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void CSRF_헤더가_없으면_403() {
        assertThat(mvc.post()
                        .uri(URL)
                        .cookie(student(), AuthCookieSupport.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(TODAY, "image/jpeg"))
                        .exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void 하루_50번까지_발급하고_51번째는_429_DAILY_LIMIT() {
        uploadOk(50);
        double reachedBefore = limitReached();

        MvcTestResult result = upload(student(), TODAY, "image/jpeg");
        assertProblem(result, HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
        assertThat(limitReached() - reachedBefore).isEqualTo(1.0);
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("오늘은 사진을 더 올릴 수 없어요");
    }

    @Test
    void 학원_날짜가_바뀌면_다시_발급한다() {
        clock.set(Instant.parse("2026-11-26T14:59:59Z")); // 서울 11/26 23:59:59
        uploadOk(50);
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");

        clock.set(Instant.parse("2026-11-26T15:00:00Z")); // 서울 11/27 00:00
        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
    }

    @Test
    void UTC_자정에는_다시_세지_않는다() {
        clock.set(Instant.parse("2026-11-25T15:00:00Z")); // 서울 11/26 00:00
        uploadOk(50);

        clock.set(Instant.parse("2026-11-26T00:00:00Z")); // UTC 자정, 서울 11/26 09:00
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
    }

    @Test
    void 서울이_아닌_학원은_그_학원_자정에_다시_발급한다() {
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Pacific/Kiritimati\",\"features\":{\"wordTest\":true}}'"
                        + " where id = ?",
                academyId);
        clock.set(Instant.parse("2026-11-26T09:59:59Z")); // 현지(UTC+14) 11/26 23:59:59, 서울 11/26 18:59
        uploadOk(50);
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");

        clock.set(Instant.parse("2026-11-26T10:00:00Z")); // 현지 11/27 00:00, 서울은 아직 11/26
        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
    }

    @Test
    void 다른_학생은_따로_센다() {
        uploadOk(50);
        long classmate = data.student(academyId, "이학생");
        data.enroll(classId, classmate);

        assertThat(upload(cookies.studentAccess(classmate, academyId), TODAY, "image/jpeg"))
                .hasStatusOk();
    }

    @Test
    void 검사에_걸린_요청은_세지_않는다() {
        uploadOk(49);
        assertProblem(upload(student(), TODAY, "image/gif"), HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
        assertProblem(upload(student(), "L2-B1-99", "image/jpeg"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(upload(student(), TOMORROW, "image/jpeg"), HttpStatus.LOCKED, "LESSON_LOCKED");

        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
    }

    @Test
    void 서명에_실패한_요청은_세지_않는다() {
        photos.failNextPresignPut();
        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);

        uploadOk(50);
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
    }

    @Test
    void 크기를_주면_그_크기로_서명한다() {
        MvcTestResult result = uploadSized(TODAY, "image/jpeg", "5242880"); // 5MB 정확히

        assertThat(result).hasStatusOk();
        assertThat(photos.lastPutLength()).hasValue(5_242_880L);
        assertThat(result).bodyJson().extractingPath("$.headers").isEqualTo(Map.of("Content-Type", "image/jpeg"));
    }

    @Test
    void 크기_1바이트는_받는다() {
        assertThat(uploadSized(TODAY, "image/jpeg", "1")).hasStatusOk();
        assertThat(photos.lastPutLength()).hasValue(1L);
    }

    @Test
    void 크기가_없거나_null이면_400_VALIDATION() {
        for (MvcTestResult result : List.of(uploadWithoutSize(student()), uploadSized(TODAY, "image/jpeg", "null"))) {
            assertProblem(result, HttpStatus.BAD_REQUEST, "VALIDATION");
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("size");
        }
        assertThat(photos.lastPutLength()).as("크기 없이는 서명하지 않음").isEmpty();
    }

    @Test
    void 본문_검증은_역할과_기능_꺼짐보다_먼저() {
        jdbc.update("update academy set settings = '{\"timezone\":\"Asia/Seoul\"}' where id = ?", academyId);
        long teacher = data.staff(academyId, "교사", "teacher");

        assertProblem(
                uploadWithoutSize(cookies.access(teacher, UserRole.TEACHER, academyId)),
                HttpStatus.BAD_REQUEST,
                "VALIDATION");
        assertProblem(uploadWithoutSize(student()), HttpStatus.BAD_REQUEST, "VALIDATION");
    }

    @Test
    void 크기가_없는_요청은_발급_한도에_세지_않는다() {
        uploadOk(49);
        assertProblem(uploadWithoutSize(student()), HttpStatus.BAD_REQUEST, "VALIDATION");

        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
    }

    @Test
    void 크기가_5MB를_넘으면_400_INVALID_IMAGE() {
        MvcTestResult result = uploadSized(TODAY, "image/jpeg", "5242881");

        assertProblem(result, HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("5MB 이하 사진만 올릴 수 있어요");
        assertThat(photos.lastPutLength()).as("크기 검사는 서명 앞").isEmpty();
    }

    @Test
    void 크기가_0_이하면_400_INVALID_IMAGE() {
        for (String size : new String[] {"0", "-1"}) {
            MvcTestResult result = uploadSized(TODAY, "image/jpeg", size);
            assertProblem(result, HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
            assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("사진이 비어 있어요. 다시 올려 주세요");
            assertThat(photos.lastPutLength()).as("크기 검사는 서명 앞").isEmpty();
        }
    }

    @Test
    void 형식과_크기가_모두_틀리면_형식_오류가_먼저() {
        MvcTestResult result = uploadSized(TODAY, "image/gif", "5242881");

        assertProblem(result, HttpStatus.BAD_REQUEST, "INVALID_IMAGE");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("JPEG·PNG 사진만 올릴 수 있어요");
    }

    @Test
    void 잠긴_회차는_크기가_틀려도_423() {
        assertProblem(uploadSized(TOMORROW, "image/jpeg", "5242881"), HttpStatus.LOCKED, "LESSON_LOCKED");
    }

    @Test
    void 크기가_범위_밖인_요청은_발급_한도에_세지_않는다() {
        uploadOk(49);
        assertProblem(uploadSized(TODAY, "image/jpeg", "5242881"), HttpStatus.BAD_REQUEST, "INVALID_IMAGE");

        assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT");
    }

    @Test
    void 크기에_문자열이면_400_VALIDATION() {
        assertProblem(uploadSized(TODAY, "image/jpeg", "\"100\""), HttpStatus.BAD_REQUEST, "VALIDATION");
    }

    @Test
    void 한도가_찬_학생도_기능이_꺼지면_404가_먼저() {
        uploadOk(50);
        jdbc.update("update academy set settings = '{\"timezone\":\"Asia/Seoul\"}' where id = ?", academyId);
        entityManager.clear(); // 앞 요청이 읽은 학원 설정을 테스트 트랜잭션 캐시에서 비움

        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
    }

    @Test
    void 한도가_찬_학생도_허용_반_밖이면_404가_먼저() {
        uploadOk(50);
        long otherClass = data.clazz(academyId, "L2-B1", "겨울 그린 B반", TestData.uniqueAccessCode(), "active");
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},\"wordTest\":{\"classIds\":["
                        + otherClass + "]}}",
                academyId);
        entityManager.clear();

        assertProblem(upload(student(), TODAY, "image/jpeg"), HttpStatus.NOT_FOUND, "FEATURE_DISABLED");
    }

    @Test
    void 기능이_꺼져도_기존_회차_상세는_그대로() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertThat(mvc.get()
                        .uri("/api/v1/student/lessons/" + TODAY)
                        .cookie(student())
                        .exchange())
                .hasStatusOk();
    }

    /** 단어시험 켜기 + AI 채점(제출에 채점 작업이 생기는 흐름). 채점 방식 기본값은 self라 AI 흐름 테스트는 이것을 쓴다(ADR 0052) */
    static void enableWordTest(JdbcTemplate jdbc, long academyId) {
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},"
                        + "\"wordTest\":{\"grading\":\"ai\"}}' where id = ?",
                academyId);
    }

    /** 단어시험 켜기, 채점 방식 설정 없음(기본 self — 스스로 채점) */
    static void enableSelfMarking(JdbcTemplate jdbc, long academyId) {
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true}}'"
                        + " where id = ?",
                academyId);
    }

    /** 단어시험 켜기, 정답만 보기(view, ADR 0055) */
    static void enableAnswerView(JdbcTemplate jdbc, long academyId) {
        jdbc.update(
                "update academy set settings = '{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},"
                        + "\"wordTest\":{\"grading\":\"view\"}}' where id = ?",
                academyId);
    }

    private void enableWordTest(long academyId) {
        enableWordTest(jdbc, academyId);
    }

    private Cookie student() {
        return cookies.studentAccess(studentId, academyId);
    }

    /** 업로드 한도에 걸린 누적 횟수(지표). 빈이 테스트 사이에 공유돼 차이로 본다 */
    private double limitReached() {
        Counter counter =
                meters.find("jg4seasons.wordtest.upload.limit.reached").counter();
        return counter == null ? 0 : counter.count();
    }

    private void uploadOk(int times) {
        for (int i = 0; i < times; i++) {
            assertThat(upload(student(), TODAY, "image/jpeg")).hasStatusOk();
        }
    }

    private MvcTestResult upload(Cookie access, String lessonCode, String contentType) {
        return post(access, body(lessonCode, contentType));
    }

    private MvcTestResult uploadWithoutSize(Cookie access) {
        return post(access, "{\"lessonCode\":\"" + TODAY + "\",\"contentType\":\"image/jpeg\"}");
    }

    /** size를 그대로 JSON 값으로 넣는다(숫자 또는 문자열 리터럴 그대로) */
    private MvcTestResult uploadSized(String lessonCode, String contentType, String sizeJson) {
        return post(
                student(),
                "{\"lessonCode\":\"" + lessonCode + "\",\"contentType\":\"" + contentType + "\",\"size\":" + sizeJson
                        + "}");
    }

    private MvcTestResult post(Cookie access, String json) {
        return mvc.post()
                .uri(URL)
                .cookie(access, AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private static String body(String lessonCode, String contentType) {
        return "{\"lessonCode\":\"" + lessonCode + "\",\"contentType\":\"" + contentType + "\",\"size\":1000}";
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }
}
