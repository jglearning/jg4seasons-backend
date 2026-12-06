package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5.2 학생 관리·5.4 현황 계약: 검증(400)과 접근 규칙(401·403). 모든 경로가 구현됐다(이슈 #29) — 실제 동작은 StudentAdminTest·DashboardTest.
 */
@IntegrationTest
@Transactional
class StudentAdminContractTest {

    /** 메서드 · 경로 · 유효한 본문(null = 본문 없음) */
    record Call(HttpMethod method, String path, String body) {}

    static final List<Call> CALLS = List.of(
            new Call(HttpMethod.GET, "/api/v1/admin/classes/1/students", null),
            new Call(
                    HttpMethod.POST,
                    "/api/v1/admin/classes/1/students",
                    "{\"students\":[{\"name\":\"김민준\",\"school\":\"A중\",\"grade\":\"중1\"},{\"name\":\"이서연\"}]}"),
            new Call(
                    HttpMethod.POST,
                    "/api/v1/admin/classes/1/students/personal-codes/regenerate",
                    "{\"studentIds\":[1,2]}"),
            new Call(HttpMethod.PATCH, "/api/v1/admin/students/1", "{\"name\":\"김민준\",\"status\":\"inactive\"}"),
            new Call(HttpMethod.POST, "/api/v1/admin/students/1/move", "{\"toClassId\":2}"),
            new Call(HttpMethod.POST, "/api/v1/admin/students/search", "{\"name\":\"김\"}"),
            new Call(HttpMethod.GET, "/api/v1/admin/dashboard", null));

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long adminId;
    long teacherId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("학생 계약 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "김교사", "teacher");
    }

    private Cookie[] as(long userId, UserRole role) {
        return new Cookie[] {cookies.access(userId, role, academyId), AuthCookieSupport.csrf()};
    }

    private MvcTestResult call(Call c, Cookie[] who, boolean withCsrf) {
        var request = mvc.method(c.method()).uri(c.path());
        if (who != null) {
            request = request.cookie(who);
        }
        if (withCsrf) {
            request = request.header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        }
        if (c.body() != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(c.body());
        }
        return request.exchange();
    }

    private MvcTestResult asAdmin(HttpMethod method, String path, String body) {
        return call(new Call(method, path, body), as(adminId, UserRole.ADMIN), true);
    }

    private static void assertValidation(MvcTestResult result, String field) {
        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo(field);
    }

    @Test
    void 교사는_403() {
        for (Call c : CALLS) {
            assertThat(call(c, as(teacherId, UserRole.TEACHER), true))
                    .as(c.method() + " " + c.path())
                    .hasStatus(403);
        }
    }

    @Test
    void 쿠키가_없으면_401() {
        assertThat(call(CALLS.get(0), null, false)).hasStatus(401);
        assertThat(call(CALLS.get(6), null, false)).hasStatus(401);
    }

    @Test
    void 상태를_바꾸는_요청에_X_CSRF가_없으면_403() {
        for (Call c : CALLS) {
            if (c.method() != HttpMethod.GET) {
                assertThat(call(c, as(adminId, UserRole.ADMIN), false))
                        .as(c.method() + " " + c.path())
                        .hasStatus(403);
            }
        }
    }

    @Test
    void 학생_등록_요청이_틀리면_400() {
        String url = "/api/v1/admin/classes/1/students";
        String fiftyOne = IntStream.rangeClosed(1, 51)
                .mapToObj(i -> "{\"name\":\"학생" + i + "\"}")
                .collect(Collectors.joining(",", "{\"students\":[", "]}"));

        assertValidation(asAdmin(HttpMethod.POST, url, "{\"students\":[]}"), "students");
        assertValidation(asAdmin(HttpMethod.POST, url, fiftyOne), "students");
        assertValidation(asAdmin(HttpMethod.POST, url, "{\"students\":[{\"name\":\"  \"}]}"), "students[0].name");
        assertValidation(
                asAdmin(HttpMethod.POST, url, "{\"students\":[{\"name\":\"" + "가".repeat(31) + "\"}]}"),
                "students[0].name");
        assertValidation(
                asAdmin(
                        HttpMethod.POST,
                        url,
                        "{\"students\":[{\"name\":\"a\",\"school\":\"" + "가".repeat(51) + "\"}]}"),
                "students[0].school");
        assertValidation(
                asAdmin(HttpMethod.POST, url, "{\"students\":[{\"name\":\"a\",\"grade\":\"" + "가".repeat(11) + "\"}]}"),
                "students[0].grade");
    }

    @Test
    void 지정_코드_형식이_틀리면_400() {
        String url = "/api/v1/admin/classes/1/students";
        // 숫자 4자리 문자열만: 짧음·김·글자 섞임·전각 숫자·앞 공백
        for (String bad : List.of("\"123\"", "\"12345\"", "\"12a4\"", "\"１２３４\"", "\" 123\"", "\"  \"")) {
            assertValidation(
                    asAdmin(HttpMethod.POST, url, "{\"students\":[{\"name\":\"a\",\"personalCode\":" + bad + "}]}"),
                    "students[0].personalCode");
        }
        // 문자열 칸에 숫자는 엄격 JSON이 막는다(0으로 시작하는 번호가 사라지지 않게)
        MvcTestResult number = asAdmin(HttpMethod.POST, url, "{\"students\":[{\"name\":\"a\",\"personalCode\":1234}]}");
        assertThat(number).hasStatus(400);
        assertThat(number).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
    }

    @Test
    void 명세에_없는_칸은_400() {
        // 학생 개인정보는 이름·학교·학년만 — 전화 같은 칸은 받지 않는다
        MvcTestResult result = asAdmin(
                HttpMethod.POST,
                "/api/v1/admin/classes/1/students",
                "{\"students\":[{\"name\":\"a\",\"phone\":\"010\"}]}");

        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
    }

    @Test
    void 재발급_이동_변경_검색_요청이_틀리면_400() {
        String regenerate = "/api/v1/admin/classes/1/students/personal-codes/regenerate";
        assertValidation(asAdmin(HttpMethod.POST, regenerate, "{\"studentIds\":[]}"), "studentIds");
        assertValidation(asAdmin(HttpMethod.POST, regenerate, "{\"studentIds\":[null]}"), "studentIds[0]");

        assertValidation(asAdmin(HttpMethod.PATCH, "/api/v1/admin/students/1", "{\"status\":\"left\"}"), "status");
        assertValidation(
                asAdmin(HttpMethod.PATCH, "/api/v1/admin/students/1", "{\"name\":\"" + "가".repeat(31) + "\"}"), "name");

        assertValidation(asAdmin(HttpMethod.POST, "/api/v1/admin/students/1/move", "{}"), "toClassId");

        assertValidation(asAdmin(HttpMethod.POST, "/api/v1/admin/students/search", "{\"name\":\" \"}"), "name");
    }

    @Test
    void 학생_변경의_칸_검사() {
        String url = "/api/v1/admin/students/1";
        assertValidation(asAdmin(HttpMethod.PATCH, url, "{\"name\":\"  \"}"), "name");
        assertValidation(asAdmin(HttpMethod.PATCH, url, "{\"name\":\" \\n \"}"), "name");
        assertValidation(asAdmin(HttpMethod.PATCH, url, "{\"name\":\"\"}"), "name");
        assertValidation(asAdmin(HttpMethod.PATCH, url, "{\"school\":\"" + "가".repeat(51) + "\"}"), "school");
        assertValidation(asAdmin(HttpMethod.PATCH, url, "{\"grade\":\"" + "가".repeat(11) + "\"}"), "grade");
        // 앞뒤·사이 공백·줄바꿈이 있어도 글자가 있으면 이름이다(앞뒤는 지움). 학교·학년 빈 문자열은 지우기
        String real = "/api/v1/admin/students/" + new TestData(jdbc).student(academyId, "김민준");
        MvcTestResult renamed = asAdmin(HttpMethod.PATCH, real, "{\"name\":\" 김 민준\\n\"}");
        assertThat(renamed).hasStatusOk();
        assertThat(renamed).bodyJson().extractingPath("$.name").isEqualTo("김 민준");
        assertThat(asAdmin(HttpMethod.PATCH, real, "{\"school\":\"\",\"grade\":\"\"}"))
                .hasStatusOk();
    }

    @Test
    void 학생_변경에_바꿀_값이_없으면_400() {
        // 단어 학습 저장·진도표 수정과 같은 규칙: 아무것도 바꾸지 않는 요청은 성공으로 보이지 않게 막는다
        assertValidation(asAdmin(HttpMethod.PATCH, "/api/v1/admin/students/1", "{}"), "body");
        assertValidation(asAdmin(HttpMethod.PATCH, "/api/v1/admin/students/1", "{\"name\":null}"), "body");
    }

    @Test
    void 상한값은_통과한다() {
        String fifty = IntStream.rangeClosed(1, 50)
                .mapToObj(i -> "{\"name\":\"" + "가".repeat(30) + "\",\"school\":\"" + "나".repeat(50) + "\",\"grade\":\""
                        + "다".repeat(10) + "\"}")
                .collect(Collectors.joining(",", "{\"students\":[", "]}"));
        String fiftyIds =
                IntStream.rangeClosed(1, 50).mapToObj(Integer::toString).collect(Collectors.joining(",", "[", "]"));

        long classId = new TestData(jdbc).clazz(academyId, "L2-B1", "상한 반", TestData.uniqueAccessCode(), "active");

        assertThat(asAdmin(HttpMethod.POST, "/api/v1/admin/classes/" + classId + "/students", fifty))
                .hasStatus(201);
        // 검증은 통과하고 반 확인에서 404(그 반 학생이 아님)
        assertThat(asAdmin(
                        HttpMethod.POST,
                        "/api/v1/admin/classes/" + classId + "/students/personal-codes/regenerate",
                        "{\"studentIds\":" + fiftyIds + "}"))
                .hasStatus(404);
    }

    @Test
    void 개인_코드_재발급_인원이_틀리면_400() {
        String url = "/api/v1/admin/classes/1/students/personal-codes/regenerate";
        String fiftyOne =
                IntStream.rangeClosed(1, 51).mapToObj(Integer::toString).collect(Collectors.joining(",", "[", "]"));

        assertValidation(asAdmin(HttpMethod.POST, url, "{\"studentIds\":" + fiftyOne + "}"), "studentIds");
        assertValidation(asAdmin(HttpMethod.POST, url, "{}"), "studentIds");
    }

    @Test
    void 역할이_맞지_않아도_틀린_본문은_403보다_400이_먼저다() {
        // 순서: 인증 → 본문·경로 값 검증 → 역할(@RolesAllowed). 칸 이름만 드러나고 데이터는 아니다(issues.md) — 바뀌면 이 테스트가 알린다
        MvcTestResult result = call(
                new Call(HttpMethod.POST, "/api/v1/admin/classes/1/students", "{\"students\":[]}"),
                as(teacherId, UserRole.TEACHER),
                true);

        assertValidation(result, "students");
    }
}
