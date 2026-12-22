package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.NewClass;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
 * 시작 회차가 있는 반(ADR 0058)의 교사 화면. 반은 운영과 같은 경로(ClassManagement.create)로 만든다 — 시작 회차 7, 개강일 = 오늘(화), 화·목, 진도표 18행. 매트릭스·진도표·휴강
 * 편집은 받은 행으로 계산하고, 앞 회차 상세는 404.
 */
@IntegrationTest
@Transactional
class StartLessonTeacherTest {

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

    TestData data;
    long academyId;
    long teacherId;
    long classId;
    long studentId;

    @BeforeEach
    void setUp() {
        clock.set(NOON);
        data = new TestData(jdbc);
        academyId = data.academy("시작 회차 학원");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = classes.create(
                        academyId,
                        new NewClass(
                                "가반",
                                books.findLessons("L2-B1").orElseThrow(),
                                7,
                                TODAY,
                                List.of(2, 4),
                                Set.of(teacherId)),
                        data.adminActor(academyId))
                .id();
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private MvcTestResult get(String path) {
        return mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + path)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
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
    void 매트릭스_기본_범위는_진도표_앞_8열이고_시작_회차부터() {
        MvcTestResult result = get("/matrix");

        assertThat(result).hasStatusOk();
        // 범위를 주지 않으면 오늘 seq가 든 8개 묶음(seq 1~8 = 회차 7~14)
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.number"))
                .containsExactly(7, 8, 9, 10, 11, 12, 13, 14);
        // 앞 회차가 없으니 밀린 칸도 없다
        assertThat(this.<List<Boolean>>read(result, "$..overdue")).isNotEmpty().containsOnly(false);
    }

    @Test
    void 개강_뒤_밀린_칸은_시작_회차부터만() {
        // 개강일이 일주일 전(화): 11/3 = 7회차, 11/5 = 8회차, 오늘 11/10 = 9회차
        long lateClass = classes.create(
                        academyId,
                        new NewClass(
                                "나반",
                                books.findLessons("L2-B1").orElseThrow(),
                                7,
                                TODAY.minusDays(7),
                                List.of(2, 4),
                                Set.of(teacherId)),
                        data.adminActor(academyId))
                .id();
        long late = data.student(academyId, "나학생");
        data.enroll(lateClass, late);

        MvcTestResult result = mvc.get()
                .uri("/api/v1/teacher/classes/" + lateClass + "/matrix")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();

        assertThat(result).hasStatusOk();
        String cells = "$.cells['" + late + "']";
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-07'].overdue")
                .isEqualTo(true);
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-08'].overdue")
                .isEqualTo(true);
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-09'].overdue")
                .isEqualTo(false);
        assertThat(this.<List<Boolean>>read(result, "$..overdue"))
                .filteredOn(o -> o)
                .hasSize(2);
    }

    @Test
    void 학생_상세는_진도표_회차만() {
        MvcTestResult result = get("/students/" + studentId);

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.lessons[*].code");
        assertThat(codes).startsWith("L2-B1-07").doesNotContain("L2-B1-01", "L2-B1-06");
    }

    @Test
    void 관리자_현황은_시작_회차가_지금_회차() {
        long adminId = data.staff(academyId, "가관리자", "admin");

        MvcTestResult result = mvc.get()
                .uri("/api/v1/admin/dashboard")
                .cookie(cookies.access(adminId, UserRole.ADMIN, academyId))
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.classes[0].current.seq").isEqualTo(1);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[0].current.lesson.code")
                .isEqualTo("L2-B1-07");
    }

    @Test
    void 매트릭스_전체_범위는_18열() {
        MvcTestResult result = get("/matrix?fromSeq=1&toSeq=18");

        assertThat(result).hasStatusOk();
        List<Integer> numbers = read(result, "$.sessions[*].lesson.number");
        assertThat(numbers).hasSize(18).startsWith(7).endsWith(24);
    }

    @Test
    void 진도표는_18행이고_첫_행이_시작_회차() {
        MvcTestResult result = get("/sessions");

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].lesson.code");
        assertThat(codes).hasSize(18).startsWith("L2-B1-07").endsWith("L2-B1-24");
        assertThat(result).bodyJson().extractingPath("$.items[0].seq").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.items[0].scheduledDate").isEqualTo("2026-11-10");
    }

    @Test
    void 첫_행을_휴강하고_밀면_19행이고_시작_회차가_다음_수업일로() {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/teacher/classes/" + classId + "/sessions/1/cancel")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftFollowing\":true}")
                .exchange();

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].lesson.code");
        assertThat(codes)
                .hasSize(19)
                .startsWith("L2-B1-07", "L2-B1-07", "L2-B1-08")
                .endsWith("L2-B1-24");
        assertThat(result).bodyJson().extractingPath("$.items[0].status").isEqualTo("cancelled");
        assertThat(result).bodyJson().extractingPath("$.items[1].scheduledDate").isEqualTo("2026-11-12");
    }

    @Test
    void 앞_회차_상세는_404이고_시작_회차는_200() {
        data.lessonContent("L2-B1-01", 1, 1, List.of("us_w"));
        data.lessonContent("L2-B1-07", 1, 1, List.of("us_w"));

        MvcTestResult front = get("/lessons/L2-B1-01");

        assertThat(front).hasStatus(404);
        assertThat(front).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(get("/lessons/L2-B1-07")).hasStatusOk();
    }
}
