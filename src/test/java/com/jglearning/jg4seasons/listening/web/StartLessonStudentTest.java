package com.jglearning.jg4seasons.listening.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.NewClass;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import jakarta.persistence.EntityManager;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시작 회차가 있는 반(ADR 0058)의 학생 화면. 반은 운영과 같은 경로(ClassManagement.create)로 만든다 — 시작 회차 7, 개강일 = 오늘(화), 화·목. 앞 회차(1~6)는 진도표에
 * 행이 없어 목록에 없고, 밀리지 않고, 열 수 없다.
 */
@IntegrationTest
@Transactional
class StartLessonStudentTest {

    static final Instant NOON = Instant.parse("2026-11-10T03:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    ClassManagement classes;

    @Autowired
    BookDirectory books;

    @Autowired
    EntityManager entityManager;

    TestData data;
    long academyId;
    long classId;
    long studentId;
    Map<String, Long> frontTracks;

    @BeforeEach
    void setUp() {
        clock.set(NOON);
        data = new TestData(jdbc);
        academyId = data.academy("시작 회차 학원");
        classId = classes.create(
                        academyId,
                        new NewClass("가반", books.findLessons("L2-B1").orElseThrow(), 7, TODAY, List.of(2, 4), Set.of()),
                        data.adminActor(academyId))
                .id();
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
        data.lessonContent("L2-B1-07", 1, 1, List.of("us_w"));
        frontTracks = data.lessonContent("L2-B1-01", 1, 1, List.of("us_w"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private MvcTestResult get(String uri) {
        return mvc.get()
                .uri(uri)
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }

    private static <T> T read(MvcTestResult result, String path) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), path);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 회차_목록은_시작_회차부터() {
        MvcTestResult result = get("/api/v1/student/classes/" + classId + "/lessons");

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.groups[*].lessons[*].code");
        assertThat(codes).hasSize(18).startsWith("L2-B1-07", "L2-B1-08").endsWith("L2-B1-24");
        assertThat(codes).doesNotContain("L2-B1-01", "L2-B1-06");
        // 첫 묶음(교재 묶음 1 = 1~8회차)에는 7·8회차만
        assertThat(this.<List<String>>read(result, "$.groups[0].lessons[*].code"))
                .containsExactly("L2-B1-07", "L2-B1-08");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.groups[0].lessons[0].state")
                .isEqualTo("today");
    }

    @Test
    void 홈은_시작_회차가_오늘이고_밀린_수업이_없다() {
        MvcTestResult result = get("/api/v1/student/home");

        assertThat(result).hasStatusOk();
        var json = assertThat(result).bodyJson();
        json.extractingPath("$.today.seq").isEqualTo(1);
        json.extractingPath("$.today.lesson.code").isEqualTo("L2-B1-07");
        json.extractingPath("$.overdue.length()").isEqualTo(0);
        json.extractingPath("$.stats.overdueLessons").isEqualTo(0);
        json.extractingPath("$.stats.totalLessons").isEqualTo(18);
    }

    @Test
    void 앞_회차_상세는_404이고_시작_회차는_200() {
        MvcTestResult front = get("/api/v1/student/lessons/L2-B1-01");

        assertThat(front).hasStatus(404);
        assertThat(front).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(get("/api/v1/student/lessons/L2-B1-07")).hasStatusOk();
    }

    @Test
    void 미래_회차를_허용해도_앞_회차는_404() {
        data.lessonContent("L2-B1-08", 1, 1, List.of("us_w"));
        assertThat(get("/api/v1/student/lessons/L2-B1-08")).as("허용 전 내일 회차").hasStatus(423);
        // 반은 JPA로 만들었으니, jdbc로 바꾼 값을 다시 읽게 영속성 컨텍스트를 비운다
        entityManager.flush();
        jdbc.update("update `class` set allow_future_lessons = true where id = ?", classId);
        entityManager.clear();

        assertThat(get("/api/v1/student/lessons/L2-B1-08")).as("허용 뒤 내일 회차").hasStatusOk();
        assertThat(get("/api/v1/student/lessons/L2-B1-01")).hasStatus(404);
    }

    @Test
    void 개강_뒤_밀린_수업은_시작_회차부터만_센다() {
        // 개강일이 일주일 전(화): 11/3 = 7회차, 11/5 = 8회차, 오늘 11/10 = 9회차
        long lateClass = classes.create(
                        academyId,
                        new NewClass(
                                "나반",
                                books.findLessons("L2-B1").orElseThrow(),
                                7,
                                TODAY.minusDays(7),
                                List.of(2, 4),
                                Set.of()),
                        data.adminActor(academyId))
                .id();
        studentId = data.student(academyId, "나학생");
        data.enroll(lateClass, studentId);

        MvcTestResult result = get("/api/v1/student/home");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.today.lesson.code").isEqualTo("L2-B1-09");
        assertThat(this.<List<String>>read(result, "$.overdue[*].lesson.code")).containsExactly("L2-B1-07", "L2-B1-08");
        assertThat(result).bodyJson().extractingPath("$.stats.overdueLessons").isEqualTo(2);
        assertThat(result).bodyJson().extractingPath("$.stats.totalLessons").isEqualTo(18);
    }

    @Test
    void 앞_회차_청취_기록은_404이고_남지_않는다() {
        MvcTestResult result = mvc.post()
                .uri(FlushTest.URL)
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(cookies.studentAccess(studentId, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .content(FlushTest.body(FlushTest.newSession(), frontTracks.get("p1:us_w"), FlushTest.seg(0, 1000)))
                .exchange();

        assertThat(result).hasStatus(404);
        assertThat(jdbc.queryForObject(
                        "select count(*) from listening_session where student_id = ?", Integer.class, studentId))
                .isZero();
    }
}
