package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.AuthIdentity;
import com.jglearning.jg4seasons.auth.AuthIdentityRepository;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/** 4.9 미리보기 학생으로 들어가기 · 4.10 처음부터 다시(TCH-10, ADR 0047·0048). */
@IntegrationTest
@Transactional
class TeacherPreviewTest {

    static final AtomicInteger IP_SEQ = new AtomicInteger(1);
    static final String PASSWORD = "preview-pass-1234";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder encoder;

    @Autowired
    AuthIdentityRepository identities;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long teacherId;
    long taughtClass;
    long otherClass;

    @BeforeEach
    void setUp() {
        clock.set(Clock.systemUTC().instant().truncatedTo(ChronoUnit.SECONDS));
        data = new TestData(jdbc);
        academyId = data.academy("미리보기 학원");
        teacherId = data.staff(academyId, "김교사", "teacher");
        taughtClass = data.clazz(academyId, "L2-B1", "담당 반", TestData.uniqueAccessCode(), "active");
        otherClass = data.clazz(academyId, "L2-B1", "남의 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(taughtClass, teacherId);
        // 운영에서 반을 만들면 진도표가 생긴다(ADR-09). 학생 홈은 진도표가 있어야 열린다
        data.session(taughtClass, 1, "L2-B1-01", LocalDate.of(2026, 11, 2), "scheduled");
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private MvcTestResult post(String path, Cookie access) {
        return mvc.post()
                .uri(path)
                .cookie(access, AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange();
    }

    private MvcTestResult enter(long actorId, UserRole role, long classId) {
        return post("/api/v1/teacher/classes/" + classId + "/preview", cookies.access(actorId, role, academyId));
    }

    private MvcTestResult enter(long classId) {
        return enter(teacherId, UserRole.TEACHER, classId);
    }

    private MvcTestResult reset(long classId) {
        return post(
                "/api/v1/teacher/classes/" + classId + "/preview/reset",
                cookies.access(teacherId, UserRole.TEACHER, academyId));
    }

    private static List<String> setCookies(MvcTestResult result) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
    }

    private static String setCookie(MvcTestResult result, String name) {
        return setCookies(result).stream()
                .filter(c -> c.startsWith(name + "="))
                .findFirst()
                .orElseThrow();
    }

    private static Cookie cookie(Cookie[] all, String name) {
        return Arrays.stream(all)
                .filter(c -> c.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private long previewOf(long classId) {
        return jdbc.queryForObject(
                "select student_id from class_preview where class_id = ? and owner_id = ?",
                Long.class,
                classId,
                teacherId);
    }

    private int auditCount() {
        return jdbc.queryForObject("select count(*) from audit_log where academy_id = ?", Integer.class, academyId);
    }

    private int revokedRowsOf(long userId) {
        return jdbc.queryForObject(
                "select count(*) from refresh_token where user_id = ? and revoked_at is not null",
                Integer.class,
                userId);
    }

    private int liveRowsOf(long userId) {
        return jdbc.queryForObject(
                "select count(*) from refresh_token where user_id = ? and revoked_at is null", Integer.class, userId);
    }

    /** 직원에게 비밀번호 수단을 만든다(로그인 아이디 staff{id}) */
    private void registerPassword(long userId) {
        identities.save(AuthIdentity.password(userId, "staff" + userId, encoder.encode(PASSWORD), clock.instant()));
    }

    /** 실제 교사 로그인(한 기기). 그 기기의 쿠키 */
    private Cookie[] teacherLogin() {
        return staffLogin(teacherId);
    }

    /** 실제 직원 로그인(한 기기, access에 sid 있음). registerPassword 먼저 */
    private Cookie[] staffLogin(long userId) {
        String ip = "198.18.1." + IP_SEQ.getAndIncrement();
        MvcTestResult login = mvc.post()
                .uri("/api/v1/auth/staff/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"staff" + userId + "\",\"password\":\"" + PASSWORD + "\"}")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .exchange();
        assertThat(login).hasStatusOk();
        return login.getResponse().getCookies();
    }

    @Test
    void 담당_교사가_들어가면_학생_쿠키와_학생_모양_응답() throws Exception {
        MvcTestResult result = enter(taughtClass);

        assertThat(result).hasStatusOk();
        long previewId = previewOf(taughtClass);
        assertThat(result).bodyJson().extractingPath("$.user.id").asNumber().isEqualTo((int) previewId);
        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo("미리보기 학생");
        assertThat(result).bodyJson().extractingPath("$.user.role").isEqualTo("student");
        assertThat(result).bodyJson().extractingPath("$.class.id").asNumber().isEqualTo((int) taughtClass);
        assertThat(result).bodyJson().extractingPath("$.class.name").isEqualTo("담당 반");

        // 이름·Path가 교사 쿠키와 같아야 덮어쓴다
        assertThat(setCookie(result, "access")).contains("Path=/api;", "HttpOnly", "SameSite=Lax");
        assertThat(setCookie(result, "refresh"))
                .contains("Path=/api/v1/auth;", "HttpOnly", "SameSite=Lax", "Max-Age=7200");
        assertThat(setCookie(result, "csrf")).doesNotContain("HttpOnly");
        String body = result.getResponse().getContentAsString();
        Cookie[] sent = result.getResponse().getCookies();
        assertThat(body)
                .doesNotContain(cookie(sent, "access").getValue())
                .doesNotContain(cookie(sent, "refresh").getValue());
    }

    @Test
    void 실제_교사_로그인으로_들어가면_그_기기_교사_refresh만_끊김() {
        registerPassword(teacherId);
        Cookie[] deviceA = teacherLogin();
        Cookie[] deviceB = teacherLogin();

        assertThat(post("/api/v1/teacher/classes/" + taughtClass + "/preview", cookie(deviceA, "access")))
                .hasStatusOk();

        assertThat(mvc.post().uri("/api/v1/auth/refresh").cookie(cookie(deviceA, "refresh")))
                .hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/auth/refresh").cookie(cookie(deviceB, "refresh")))
                .hasStatusOk();
    }

    @Test
    void 실제_교사_로그인으로_처음부터_다시도_그_기기_교사_refresh만_끊김() {
        registerPassword(teacherId);
        Cookie[] deviceA = teacherLogin();
        Cookie[] deviceB = teacherLogin();

        assertThat(post("/api/v1/teacher/classes/" + taughtClass + "/preview/reset", cookie(deviceA, "access")))
                .hasStatusOk();

        assertThat(mvc.post().uri("/api/v1/auth/refresh").cookie(cookie(deviceA, "refresh")))
                .hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/auth/refresh").cookie(cookie(deviceB, "refresh")))
                .hasStatusOk();
    }

    @Test
    void 받은_access로_학생_홈과_me_preview_true() {
        Cookie access = cookie(enter(taughtClass).getResponse().getCookies(), "access");

        assertThat(mvc.get().uri("/api/v1/student/home").cookie(access)).hasStatusOk();
        assertThat(mvc.get().uri("/api/v1/me").cookie(access))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.preview")
                .isEqualTo(true);
    }

    @Test
    void 두_번_들어가면_같은_학생() {
        enter(taughtClass);
        long first = previewOf(taughtClass);

        assertThat(enter(taughtClass))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.user.id")
                .asNumber()
                .isEqualTo((int) first);
    }

    @Test
    void 관리자는_담당_아닌_반도_200() {
        long adminId = data.staff(academyId, "관리자", "admin");

        assertThat(enter(adminId, UserRole.ADMIN, otherClass)).hasStatusOk();
    }

    @Test
    void 처음부터_다시는_새_학생이고_옛_학생_refresh는_끊김() {
        Cookie oldRefresh = cookie(enter(taughtClass).getResponse().getCookies(), "refresh");
        long old = previewOf(taughtClass);

        MvcTestResult result = reset(taughtClass);

        assertThat(result).hasStatusOk();
        long fresh = previewOf(taughtClass);
        assertThat(fresh).isNotEqualTo(old);
        assertThat(result).bodyJson().extractingPath("$.user.id").asNumber().isEqualTo((int) fresh);
        assertThat(mvc.post().uri("/api/v1/auth/refresh").cookie(oldRefresh)).hasStatus(401);
    }

    @Test
    void X_CSRF가_없으면_403() {
        Cookie access = cookies.access(teacherId, UserRole.TEACHER, academyId);

        assertThat(mvc.post()
                        .uri("/api/v1/teacher/classes/" + taughtClass + "/preview")
                        .cookie(access, AuthCookieSupport.csrf()))
                .hasStatus(403);
        assertThat(mvc.post()
                        .uri("/api/v1/teacher/classes/" + taughtClass + "/preview/reset")
                        .cookie(access, AuthCookieSupport.csrf()))
                .hasStatus(403);
    }

    @Test
    void 미리보기_학생_토큰으로_부르면_403() {
        long previewId = data.previewStudent(academyId);

        assertThat(enter(previewId, UserRole.PREVIEW_STUDENT, taughtClass)).hasStatus(403);
        assertThat(post(
                        "/api/v1/teacher/classes/" + taughtClass + "/preview/reset",
                        cookies.access(previewId, UserRole.PREVIEW_STUDENT, academyId)))
                .hasStatus(403);
    }

    @Test
    void 학생_토큰으로_부르면_403() {
        assertThat(enter(data.student(academyId, "김학생"), UserRole.STUDENT, taughtClass))
                .hasStatus(403);
    }

    /** 실제 로그인(sid 있음)한 행위자로 들어가기·처음부터 다시가 404 — 쿠키·감사 로그·행위자 세션 폐기 없음 */
    private void assertNotFoundWithoutSideEffects(long actorId, long classId) {
        registerPassword(actorId);
        Cookie access = cookie(staffLogin(actorId), "access");

        for (String path : List.of("/preview", "/preview/reset")) {
            MvcTestResult result = post("/api/v1/teacher/classes/" + classId + path, access);
            assertThat(result).hasStatus(404);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
            assertThat(setCookies(result)).as("쿠키를 내지 않는다").isEmpty();
        }
        assertThat(auditCount()).isZero();
        assertThat(revokedRowsOf(actorId)).as("행위자 세션 그대로").isZero();
        assertThat(liveRowsOf(actorId)).isEqualTo(1);
    }

    @Test
    void 담당_아닌_반은_404이고_쿠키_없고_교사_세션_그대로() {
        assertNotFoundWithoutSideEffects(teacherId, otherClass);
    }

    @Test
    void 다른_학원_반은_404() {
        long otherAcademy = data.academy("다른 학원");
        long foreign = data.clazz(otherAcademy, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");

        assertNotFoundWithoutSideEffects(teacherId, foreign);
    }

    @Test
    void 끝난_반은_404() {
        long finished = data.clazz(academyId, "L2-B1", "끝난 반", TestData.uniqueAccessCode(), "finished");
        data.assignTeacher(finished, teacherId);

        assertNotFoundWithoutSideEffects(teacherId, finished);
    }

    @Test
    void 관리자도_끝난_반은_404() {
        // 교사 범위 확인은 관리자를 반 상태와 무관하게 통과시킨다 — 미리보기는 진행 중 반만
        long adminId = data.staff(academyId, "관리자", "admin");
        long finished = data.clazz(academyId, "L2-B1", "끝난 반", TestData.uniqueAccessCode(), "finished");

        assertNotFoundWithoutSideEffects(adminId, finished);
    }

    @Test
    void 비활성_교사는_401이고_쿠키_없음() {
        // 남은 access(최대 30분)로 부른다. JPA가 사용자를 읽기 전에 바꾼다(같은 시험 트랜잭션에서 읽은 엔티티는 jdbc 변경을 못 본다)
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);
        Cookie access = cookies.access(teacherId, UserRole.TEACHER, academyId);

        for (String path : List.of("/preview", "/preview/reset")) {
            MvcTestResult result = post("/api/v1/teacher/classes/" + taughtClass + path, access);
            assertThat(result).hasStatus(401);
            assertThat(setCookies(result)).as("학생 세션을 새로 주지 않는다").isEmpty();
        }
        assertThat(auditCount()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from class_preview", Integer.class))
                .isZero();
    }

    @Test
    void 감사_로그는_들어가기_PREVIEW_ENTER_처음부터_다시_PREVIEW_RESET_한_건씩() {
        enter(taughtClass);
        reset(taughtClass);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "select actor_id, action, target_type, target_id, detail from audit_log where academy_id = ? order by id",
                academyId);
        assertThat(rows).extracting(row -> row.get("action")).containsExactly("PREVIEW_ENTER", "PREVIEW_RESET");
        for (Map<String, Object> row : rows) {
            assertThat(((Number) row.get("actor_id")).longValue()).isEqualTo(teacherId);
            assertThat(row.get("target_type")).isEqualTo("class");
            assertThat(((Number) row.get("target_id")).longValue()).isEqualTo(taughtClass);
            assertThat(row.get("detail")).isNull();
        }
    }
}
