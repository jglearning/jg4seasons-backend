package com.jglearning.jg4seasons.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지표 수집 프로그램이 읽는 앱 지표. 로그인 없이 열리고, 바깥에서는 Nginx가 막는다(NginxConfigTest).
 *
 * <p>로그인 전에 막힌 요청은 주소가 UNKNOWN으로 남아 라벨을 확인할 수 없다. 로그인해서 컨트롤러까지 보낸다. 지표는 테스트끼리 이어지므로 값이 아니라 라벨만 본다.
 */
@IntegrationTest
@Transactional
class MetricsEndpointTest {

    static final String LESSON_CODE = "L2-B1-05";
    static final String LESSON_URI = "/api/v1/student/lessons/{lessonCode}";
    static final long NO_SUCH_CLASS = 987654321L;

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
    long studentId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-10T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("테스트 학원");
        long classId = data.clazz(academyId, "L2-B1", "겨울 그린 A반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 5, LESSON_CODE, LocalDate.of(2026, 11, 10), "scheduled");
        data.lessonContent(LESSON_CODE, 1, 1, List.of("us_w"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private void getAndExpect(String uri, Cookie access, int status) {
        assertThat(mvc.get().uri(uri).cookie(access).exchange()).hasStatus(status);
    }

    private String scrape() throws Exception {
        var result = mvc.get().uri("/actuator/prometheus").exchange();
        assertThat(result).hasStatusOk();
        return result.getResponse().getContentAsString();
    }

    /** 이 주소·상태 코드의 응답 시간 구간(le) */
    private static Set<String> buckets(String scrape, String uri, int status) {
        Pattern le = Pattern.compile("le=\"([^\"]+)\"");
        return scrape.lines()
                .filter(line -> line.startsWith("http_server_requests_seconds_bucket{"))
                .filter(line -> line.contains("uri=\"" + uri + "\"") && line.contains("status=\"" + status + "\""))
                .map(le::matcher)
                .filter(Matcher::find)
                .map(matcher -> matcher.group(1))
                .collect(Collectors.toSet());
    }

    @Test
    void 지표는_로그인_없이_읽을_수_있다() {
        var result = mvc.get().uri("/actuator/prometheus").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyText().contains("hikaricp_connections", "jvm_memory_used_bytes");
    }

    // 알림식이 이 이름을 쓴다. 이름이 바뀌거나 빠지면 알림식에 값이 들어오지 않는다. 이름 바로 뒤가 공백이면 라벨이 없다
    @Test
    void 직접_만든_카운터_4개는_정한_이름으로_라벨_없이_나온다() throws Exception {
        List<String> counters = scrape().lines()
                .filter(line -> line.startsWith("jg4seasons_"))
                .map(line -> line.replaceFirst(" [0-9].*$", " <값>"))
                .toList();

        assertThat(counters)
                .contains(
                        "jg4seasons_listening_segments_received_total <값>",
                        "jg4seasons_listening_segments_dropped_total <값>",
                        "jg4seasons_auth_client_ip_header_missing_total <값>",
                        "jg4seasons_auth_code_guess_limit_reached_total <값>");
    }

    // 5xx·카운터 알림식은 앱 시작 시각으로 재시작 전후를 나눈다. 이 지표가 빠지면 알림 4개가 늘 0이 된다
    // (infra/monitoring/alerts/cases.py의 no_start_time_metric_counts_nothing)
    @Test
    void 앱_시작_시각이_라벨_없이_나온다() throws Exception {
        assertThat(scrape().lines())
                .anyMatch(line -> line.matches("process_start_time_seconds [0-9][0-9.]*(E[0-9]+)?"));
    }

    @Test
    void 지표는_GET만_열린다() {
        // CSRF에서 먼저 막히면(403) 접근 규칙을 확인하지 못하므로 맞는 값을 보낸다
        var result = mvc.post()
                .uri("/actuator/prometheus")
                .cookie(AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange();

        assertThat(result).hasStatus(401);
    }

    // 일부 요청에만 구간을 넣으면 ClassCastException이 나 지표 전체를 읽지 못한다(장애 알림도 멈춘다)
    @Test
    void 성공과_4xx에_같은_응답_시간_구간이_있다() throws Exception {
        long outsider = data.student(academyId, "이학생"); // 소속 반이 없다
        getAndExpect("/api/v1/student/lessons/" + LESSON_CODE, cookies.studentAccess(studentId, academyId), 200);
        getAndExpect("/api/v1/student/lessons/" + LESSON_CODE, cookies.studentAccess(outsider, academyId), 404);

        String scrape = scrape();

        String[] expected = {"0.1", "0.25", "0.5", "1.0", "2.0", "5.0", "+Inf"};
        assertThat(buckets(scrape, LESSON_URI, 200)).containsExactlyInAnyOrder(expected);
        assertThat(buckets(scrape, LESSON_URI, 404)).containsExactlyInAnyOrder(expected);
    }

    @Test
    void 처리_중인_요청_지표는_내지_않는다() throws Exception {
        getAndExpect("/api/v1/student/lessons/" + LESSON_CODE, cookies.studentAccess(studentId, academyId), 200);

        assertThat(scrape())
                .contains("http_server_requests_seconds_count")
                .doesNotContain("http_server_requests_active");
    }

    @Test
    void 라벨에_실제_ID가_없다() throws Exception {
        long teacherId = data.staff(academyId, "박교사", "teacher");
        getAndExpect("/api/v1/student/lessons/" + LESSON_CODE, cookies.studentAccess(studentId, academyId), 200);
        getAndExpect(
                "/api/v1/teacher/classes/" + NO_SUCH_CLASS + "/matrix",
                cookies.access(teacherId, UserRole.TEACHER, academyId),
                404);

        String scrape = scrape();

        assertThat(scrape)
                .contains("uri=\"" + LESSON_URI + "\"", "uri=\"/api/v1/teacher/classes/{classId}/matrix\"")
                .doesNotContain(LESSON_CODE, String.valueOf(NO_SUCH_CLASS));
        Set<String> labels = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"")
                .matcher(scrape)
                .results()
                .map(match -> match.group(1))
                .collect(Collectors.toSet());
        assertThat(labels)
                .contains("uri")
                .doesNotContain(
                        "academy",
                        "academy_id",
                        "student",
                        "student_id",
                        "class_id",
                        "lesson",
                        "track",
                        "request_id",
                        "ip",
                        "client_ip");
    }

    // 막을 라벨 이름을 적어 두는 방식은 목록에 없는 라벨(user_id 등)을 놓친다. 요청 지표는 라벨 전체를 고정한다
    @Test
    void 요청_수_지표의_라벨은_정해진_6개뿐이다() throws Exception {
        getAndExpect("/api/v1/student/lessons/" + LESSON_CODE, cookies.studentAccess(studentId, academyId), 200);

        Pattern label = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"");
        Set<String> labels = scrape().lines()
                .filter(line -> line.startsWith("http_server_requests_seconds_count{"))
                .flatMap(line -> label.matcher(line).results())
                .map(match -> match.group(1))
                .collect(Collectors.toSet());

        assertThat(labels).containsExactlyInAnyOrder("error", "exception", "method", "outcome", "status", "uri");
    }
}
