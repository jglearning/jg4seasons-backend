package com.jglearning.jg4seasons.content.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.io.UnsupportedEncodingException;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 권의 회차 목록(03 §6, 이슈 #176): 반 만들기에서 시작 회차를 고르는 목록. number는 권 안 진도표 순서(보충 포함)이고 반 생성의 startLessonNumber에 그대로 보내는 값이다.
 * 콘텐츠는 학원 범위 밖이라 다른 학원 404 테스트는 없다.
 */
@IntegrationTest
@Transactional
class BookLessonsApiTest {

    static final String URL = "/api/v1/content/books/{bookCode}/lessons";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager entityManager;

    TestData data;
    long academyId;
    long adminId;
    long teacherId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("회차 목록 학원");
        adminId = data.staff(academyId, "가관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
    }

    private Cookie teacher() {
        return cookies.access(teacherId, UserRole.TEACHER, academyId);
    }

    private Cookie admin() {
        return cookies.access(adminId, UserRole.ADMIN, academyId);
    }

    private MvcTestResult lessons(Cookie as, String bookCode) {
        return mvc.get().uri(URL, bookCode).cookie(as).exchange();
    }

    private static <T> T read(MvcTestResult result, String path) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), path);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 교사는_권의_회차_목록을_번호_순으로_받는다() {
        MvcTestResult result = lessons(teacher(), "L2-B1");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.items[*].number"))
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 24).boxed().toList());
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(24);
        assertThat(result).bodyJson().extractingPath("$.items[0].code").isEqualTo("L2-B1-01");
        assertThat(result).bodyJson().extractingPath("$.items[0].type").isEqualTo("regular");
        assertThat(result).bodyJson().extractingPath("$.items[0].title").isEqualTo("Reading Day 1");
        assertThat(result).bodyJson().extractingPath("$.items[23].code").isEqualTo("L2-B1-24");
        // 안쪽 값(회차 id, 묶음, 지문 수)은 싣지 않는다
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[0]")
                .asMap()
                .containsOnlyKeys("number", "code", "title", "type");
    }

    @Test
    void 관리자도_받는다() {
        assertThat(lessons(admin(), "L2-B1")).hasStatusOk();
    }

    @Test
    void 보충_회차가_있는_권은_보충이_사이에_낀다() {
        MvcTestResult result = lessons(teacher(), "K-B1");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(28);
        assertThat(result).bodyJson().extractingPath("$.items[6].number").isEqualTo(7);
        assertThat(result).bodyJson().extractingPath("$.items[6].code").isEqualTo("K-B1-S1");
        assertThat(result).bodyJson().extractingPath("$.items[6].type").isEqualTo("supplement");
        assertThat(result).bodyJson().extractingPath("$.items[7].number").isEqualTo(8);
        assertThat(result).bodyJson().extractingPath("$.items[7].code").isEqualTo("K-B1-07");
        assertThat(result).bodyJson().extractingPath("$.items[27].code").isEqualTo("K-B1-S4");
    }

    @Test
    void 목록의_번호로_반을_만들면_그_회차부터_시작한다() {
        MvcTestResult list = lessons(admin(), "K-B1");
        List<String> picked = read(list, "$.items[?(@.number == 8)].code");
        assertThat(picked).hasSize(1);

        MvcTestResult created = mvc.post()
                .uri("/api/v1/admin/classes")
                .cookie(admin(), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"가반\",\"bookCode\":\"K-B1\",\"startDate\":\"2026-11-09\",\"startLessonNumber\":8,"
                        + "\"weekdays\":[1,3],\"teacherIds\":[]}")
                .exchange();

        assertThat(created).hasStatus(201);
        long classId = ((Number) read(created, "$.id")).longValue();
        entityManager.flush();
        String firstLesson = jdbc.queryForObject(
                "select l.code from class_session s join lesson l on l.id = s.lesson_id"
                        + " where s.class_id = ? and s.seq = 1",
                String.class,
                classId);
        assertThat(firstLesson).isEqualTo(picked.get(0)).isEqualTo("K-B1-07");
    }

    @Test
    void 없는_권은_404() {
        MvcTestResult result = lessons(teacher(), "L9-B9");

        assertThat(result).hasStatus(404);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("권을 찾을 수 없어요");
    }

    @Test
    void 형식이_이상한_권_코드도_404() {
        for (String code : List.of(" ", "x".repeat(100), "가나다", "L2-B1-05")) {
            MvcTestResult result = lessons(teacher(), code);

            assertThat(result).as("[" + code + "]").hasStatus(404);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        }
    }

    @Test
    void 보안_필터가_거부하는_권_코드는_서버_오류가_아니다() {
        // ..·인코딩한 %가 든 경로는 컨트롤러까지 오지 않을 수 있다(%25는 실행해 보니 400). 누가 거부하는지·본문 형식은 여기서 고정하지 않고 5xx가 아닌 것만 본다
        for (String path : List.of("/api/v1/content/books/../lessons", "/api/v1/content/books/%25/lessons")) {
            MvcTestResult result =
                    mvc.get().uri(java.net.URI.create(path)).cookie(teacher()).exchange();

            assertThat(result.getResponse().getStatus()).as(path).isBetween(400, 499);
        }
    }

    @Test
    void 권_코드는_대소문자를_구분하지_않는다() {
        MvcTestResult result = lessons(teacher(), "l2-b1");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[0].code").isEqualTo("L2-B1-01");
    }

    @Test
    void 학생은_403() {
        long studentId = data.student(academyId, "가학생");

        assertThat(lessons(cookies.studentAccess(studentId, academyId), "L2-B1"))
                .hasStatus(403);
    }

    @Test
    void 미리보기_학생은_403() {
        long previewId = data.previewStudent(academyId);

        assertThat(lessons(cookies.access(previewId, UserRole.PREVIEW_STUDENT, academyId), "L2-B1"))
                .hasStatus(403);
    }

    @Test
    void 운영자는_403() {
        long operatorId = data.operator("가운영자");

        assertThat(lessons(cookies.operatorAccess(operatorId), "L2-B1")).hasStatus(403);
    }

    @Test
    void 로그인하지_않으면_401() {
        assertThat(mvc.get().uri(URL, "L2-B1").exchange()).hasStatus(401);
    }

    @Test
    void 사용권이_없는_권도_목록은_받는다() {
        // 사용권 적용 학원: 새 반 만들기는 403이지만 회차 목록은 콘텐츠라 그대로 준다(ADR 0031 결정 1·4)
        data.enforceLicenses(academyId);

        MvcTestResult result = lessons(teacher(), "L2-B1");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(24);
        // 대조: 같은 상태에서 새 반 만들기는 막힌다 — 준비가 "사용권 없음"을 실제로 만들었는지
        assertLicenseInactive(createClass());
    }

    @Test
    void 사용권이_만료된_권도_목록은_받는다() {
        data.enforceLicenses(academyId);
        data.license(academyId, "L2-B1", LocalDate.of(2020, 1, 1), LocalDate.of(2020, 12, 31), 10);

        assertThat(lessons(teacher(), "L2-B1")).hasStatusOk();
        assertLicenseInactive(createClass());
    }

    private MvcTestResult createClass() {
        return mvc.post()
                .uri("/api/v1/admin/classes")
                .cookie(admin(), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"가반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\","
                        + "\"weekdays\":[1,3],\"teacherIds\":[]}")
                .exchange();
    }

    private static void assertLicenseInactive(MvcTestResult result) {
        assertThat(result).hasStatus(403);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("LICENSE_INACTIVE");
    }
}
