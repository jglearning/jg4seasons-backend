package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.io.UnsupportedEncodingException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교사의 반 관리(ADR 0056): 관리자 반 경로를 담당 반 안에서. 담당 아닌 반·다른 학원 반은 404(존재를 드러내지 않음), 범위는 DB의 지금 역할·담당. 교사가 만든 반은
 * 담당에 자기가 들어가고, 교사 행위자의 감사는 role=teacher
 */
@IntegrationTest
@Transactional
class TeacherClassManageTest {

    static final String URL = "/api/v1/admin/classes";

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
    long teacherId;
    long coTeacherId;
    long taughtClass;
    long finishedClass;
    long otherClass;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("교사 반 관리 학원");
        data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "가교사", "teacher");
        coTeacherId = data.staff(academyId, "나교사", "teacher");
        taughtClass = data.clazz(academyId, "L2-B1", "담당 반", TestData.uniqueAccessCode(), "active");
        finishedClass = data.clazz(academyId, "L2-B1", "끝난 담당 반", TestData.uniqueAccessCode(), "finished");
        otherClass = data.clazz(academyId, "L2-B1", "남의 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(taughtClass, teacherId);
        data.assignTeacher(taughtClass, coTeacherId);
        data.assignTeacher(finishedClass, teacherId);
        data.assignTeacher(otherClass, coTeacherId);
    }

    // 목록·상세

    @Test
    void 담당_교사는_담당_반만_목록에_보인다_끝난_반_포함() {
        MvcTestResult result = get(URL);

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.items[*].id"))
                .containsExactly((int) taughtClass, (int) finishedClass);
    }

    @Test
    void 담당_반_상세는_200_담당_아닌_반은_404() {
        assertThat(get(URL + "/" + taughtClass)).hasStatusOk();
        assertThat(get(URL + "/" + otherClass)).hasStatus(404);
    }

    @Test
    void 다른_학원_반은_404() {
        long elsewhere = data.academy("다른 학원");
        long foreign = data.clazz(elsewhere, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");

        assertThat(get(URL + "/" + foreign)).hasStatus(404);
        assertThat(patch(foreign, "{\"name\":\"바꿈\"}")).hasStatus(404);
    }

    @Test
    void 비활성_교사의_남은_access는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);

        assertThat(get(URL)).hasStatus(401);
        assertThat(patch(taughtClass, "{\"name\":\"바꿈\"}")).hasStatus(401);
    }

    // 변경·가입 코드 재발급

    @Test
    void 담당_반_변경은_200_담당_아닌_반은_404이고_그대로() {
        assertThat(patch(taughtClass, "{\"name\":\"새 이름\"}")).hasStatusOk();

        assertThat(patch(otherClass, "{\"name\":\"새 이름\"}")).hasStatus(404);
        assertThat(jdbc.queryForObject("select name from `class` where id = ?", String.class, otherClass))
                .isEqualTo("남의 반");
    }

    @Test
    void 담당_반_상태를_바꾸면_CLASS_STATUS_CHANGE_role_teacher() {
        assertThat(patch(taughtClass, "{\"status\":\"finished\"}")).hasStatusOk();

        List<Map<String, Object>> rows = audits(taughtClass, "CLASS_STATUS_CHANGE");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("actor_id", teacherId);
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("teacher");
    }

    @Test
    void 담당_반_가입_코드_재발급은_200_CODE_REGENERATE_role_teacher_담당_아닌_반은_404() {
        assertThat(post(URL + "/" + taughtClass + "/access-code/regenerate", null))
                .hasStatusOk();
        assertThat(post(URL + "/" + otherClass + "/access-code/regenerate", null))
                .hasStatus(404);

        List<Map<String, Object>> rows = audits(taughtClass, "CODE_REGENERATE");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("actor_id", teacherId);
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("teacher");
        assertThat(audits(otherClass, "CODE_REGENERATE")).isEmpty();
    }

    // 수업 요일 변경(ADR 0059). data.clazz = 화·목(0101000), 개강 2026-11-01

    @Test
    void 담당_반_요일_변경은_200_CLASS_WEEKDAYS_CHANGE_role_teacher_담당_아닌_반은_404이고_그대로() {
        String body = "{\"weekdays\":[3,5],\"fromDate\":\"2026-11-03\"}";

        assertThat(put(URL + "/" + taughtClass + "/weekdays", body)).hasStatusOk();
        assertThat(put(URL + "/" + otherClass + "/weekdays", body)).hasStatus(404);

        assertThat(weekdaysOf(taughtClass)).isEqualTo("0010100");
        assertThat(weekdaysOf(otherClass)).isEqualTo("0101000");
        List<Map<String, Object>> rows = audits(taughtClass, "CLASS_WEEKDAYS_CHANGE");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("actor_id", teacherId);
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("teacher");
        assertThat(detail(rows.get(0), "$.fromDate")).isEqualTo("2026-11-03");
        assertThat(audits(otherClass, "CLASS_WEEKDAYS_CHANGE")).isEmpty();
    }

    @Test
    void 끝난_담당_반도_요일_변경은_200() {
        // 반 상태는 보지 않는다(진도표 편집과 같음, ADR 0059)
        assertThat(put(URL + "/" + finishedClass + "/weekdays", "{\"weekdays\":[3,5],\"fromDate\":\"2026-11-03\"}"))
                .hasStatusOk();

        assertThat(weekdaysOf(finishedClass)).isEqualTo("0010100");
    }

    @Test
    void 다른_학원_반_요일_변경은_404_요일과_감사가_그대로() {
        long elsewhere = data.academy("다른 학원");
        long foreign = data.clazz(elsewhere, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");

        assertThat(put(URL + "/" + foreign + "/weekdays", "{\"weekdays\":[3,5],\"fromDate\":\"2026-11-03\"}"))
                .hasStatus(404);

        assertThat(weekdaysOf(foreign)).isEqualTo("0101000");
        assertThat(jdbc.queryForObject(
                        "select count(*) from audit_log where academy_id in (?, ?)",
                        Integer.class,
                        academyId,
                        elsewhere))
                .isZero();
    }

    private MvcTestResult put(String uri, String body) {
        return mvc.put()
                .uri(uri)
                .cookie(teacherCookies())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private String weekdaysOf(long classId) {
        entityManager.flush();
        return jdbc.queryForObject("select weekdays from `class` where id = ?", String.class, classId);
    }

    @Test
    void 다른_학원_반_가입_코드_재발급은_404_코드와_감사가_그대로() {
        long elsewhere = data.academy("다른 학원");
        String code = TestData.uniqueAccessCode();
        long foreign = data.clazz(elsewhere, "L2-B1", "다른 학원 반", code, "active");

        assertThat(post(URL + "/" + foreign + "/access-code/regenerate", null)).hasStatus(404);

        assertThat(jdbc.queryForObject("select access_code from `class` where id = ?", String.class, foreign))
                .isEqualTo(code);
        assertThat(jdbc.queryForObject(
                        "select count(*) from audit_log where academy_id in (?, ?)",
                        Integer.class,
                        academyId,
                        elsewhere))
                .isZero();
    }

    @Test
    void 담당_반_미래_회차_허용은_200_감사_없음() {
        MvcTestResult result = patch(taughtClass, "{\"allowFutureLessons\":true}");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.allowFutureLessons").isEqualTo(true);
        entityManager.flush();
        assertThat(jdbc.queryForObject(
                        "select count(*) from audit_log where academy_id = ? and target_id = ?",
                        Integer.class,
                        academyId,
                        taughtClass))
                .isZero();
    }

    // 생성

    @Test
    void 교사가_만든_반은_담당에_자기가_들어간다() {
        MvcTestResult result = post(URL, newClass("[]"));

        assertThat(result).hasStatus(201);
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.teachers[*].id"))
                .containsExactly((int) teacherId);
        long created = ((Number) JsonPath.read(body(result), "$.id")).longValue();
        List<Map<String, Object>> rows = audits(created, "CLASS_CREATE");
        assertThat(rows).hasSize(1);
        assertThat(detail(rows.get(0), "$.teacherIds")).isEqualTo(List.of((int) teacherId));
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("teacher");
        assertThat(get(URL + "/" + created)).hasStatusOk();
    }

    @Test
    void 교사가_만들어도_시작_회차가_적용된다() {
        MvcTestResult result = post(
                URL,
                "{\"name\":\"교사가 만든 반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\","
                        + "\"startLessonNumber\":5,\"weekdays\":[1,3],\"teacherIds\":[]}");

        assertThat(result).hasStatus(201);
        assertThat(result).bodyJson().extractingPath("$.startLessonNumber").isEqualTo(5);
        long created = ((Number) JsonPath.read(body(result), "$.id")).longValue();
        assertThat(jdbc.queryForObject("select count(*) from class_session where class_id = ?", Integer.class, created))
                .isEqualTo(20);
    }

    @Test
    void 자기를_넣어_보내도_담당에_한_번() {
        MvcTestResult result = post(URL, newClass("[" + teacherId + "," + coTeacherId + "]"));

        assertThat(result).hasStatus(201);
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.teachers[*].id"))
                .containsExactly((int) teacherId, (int) coTeacherId);
    }

    // 담당 교사 변경

    @Test
    void 같은_반_다른_교사를_빼면_200_removed_role_teacher() {
        assertThat(patch(taughtClass, "{\"teacherIds\":[" + teacherId + "]}")).hasStatusOk();

        List<Map<String, Object>> rows = audits(taughtClass, "CLASS_TEACHERS_CHANGE");
        assertThat(rows).hasSize(1);
        assertThat(detail(rows.get(0), "$.removed")).isEqualTo(List.of((int) coTeacherId));
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("teacher");
    }

    @Test
    void 자기를_빼면_200_그다음_그_반은_404() {
        assertThat(patch(taughtClass, "{\"teacherIds\":[" + coTeacherId + "]}")).hasStatusOk();

        assertThat(get(URL + "/" + taughtClass)).hasStatus(404);
    }

    private MvcTestResult get(String uri) {
        return mvc.get().uri(uri).cookie(teacherCookies()).exchange();
    }

    private MvcTestResult patch(long classId, String body) {
        return mvc.patch()
                .uri(URL + "/" + classId)
                .cookie(teacherCookies())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult post(String uri, String body) {
        MockMvcTester.MockMvcRequestBuilder request = mvc.post()
                .uri(uri)
                .cookie(teacherCookies())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private Cookie[] teacherCookies() {
        return new Cookie[] {cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf()};
    }

    private static String newClass(String teacherIds) {
        return "{\"name\":\"교사가 만든 반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\",\"weekdays\":[1,3],"
                + "\"teacherIds\":" + teacherIds + "}";
    }

    private List<Map<String, Object>> audits(long classId, String action) {
        entityManager.flush();
        return jdbc.queryForList(
                "select actor_id, detail from audit_log where academy_id = ? and target_type = 'class'"
                        + " and target_id = ? and action = ? order by id",
                academyId,
                classId,
                action);
    }

    private static Object detail(Map<String, Object> row, String path) {
        return JsonPath.read((String) row.get("detail"), path);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
