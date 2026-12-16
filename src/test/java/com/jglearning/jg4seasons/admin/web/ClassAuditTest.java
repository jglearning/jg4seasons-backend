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
 * 반 생성·담당 교사·반 상태 감사(ADR 0056). 기록은 clazz 서비스 한 곳 — 반 관리·교사 계정·명단 가져오기 세 경로가 모두 남기는지, 바뀐 것이 없으면 남기지 않는지,
 * 새 반은 CLASS_CREATE 한 건(teacherIds 최종 값)만인지 본다. 교사 행위자(role=teacher)는 교사에게 경로를 연 뒤의 테스트에서
 */
@IntegrationTest
@Transactional
class ClassAuditTest {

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
    long teacherA;
    long teacherB;
    long teacherC;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("감사 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherA = data.staff(academyId, "가교사", "teacher");
        teacherB = data.staff(academyId, "나교사", "teacher");
        teacherC = data.staff(academyId, "다교사", "teacher");
    }

    // 반 관리

    @Test
    void 반을_만들면_CLASS_CREATE_한_건에_최종_teacherIds와_role() {
        long classId = createClass("[" + teacherB + "," + teacherA + "," + teacherA + "]");

        List<Map<String, Object>> rows = classAudits(classId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("actor_id", adminId)
                .containsEntry("action", "CLASS_CREATE")
                .containsEntry("target_type", "class");
        assertThat(detail(rows.get(0), "$.teacherIds")).isEqualTo(List.of((int) teacherA, (int) teacherB));
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("admin");
    }

    @Test
    void 담당_교사_없이_만들면_teacherIds는_빈_배열() {
        long classId = createClass("[]");

        List<Map<String, Object>> rows = classAudits(classId);
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("CLASS_CREATE");
        assertThat(detail(rows.get(0), "$.teacherIds")).isEqualTo(List.of());
    }

    @Test
    void 담당_교사를_바꾸면_added와_removed_같은_목록이면_기록_없음() {
        long classId = createClass("[" + teacherA + "," + teacherB + "]");

        assertThat(patch(classId, "{\"teacherIds\":[" + teacherC + "," + teacherB + "]}"))
                .hasStatusOk();
        assertThat(patch(classId, "{\"teacherIds\":[" + teacherB + "," + teacherC + "]}"))
                .hasStatusOk();

        List<Map<String, Object>> changes = classAudits(classId, "CLASS_TEACHERS_CHANGE");
        assertThat(changes).hasSize(1);
        assertThat(detail(changes.get(0), "$.added")).isEqualTo(List.of((int) teacherC));
        assertThat(detail(changes.get(0), "$.removed")).isEqualTo(List.of((int) teacherA));
        assertThat(detail(changes.get(0), "$.role")).isEqualTo("admin");
        assertThat(changes.get(0)).containsEntry("actor_id", adminId);
    }

    @Test
    void 상태를_바꾸면_from과_to_같은_상태와_이름만_바꾸면_기록_없음() {
        long classId = createClass("[]");

        assertThat(patch(classId, "{\"status\":\"finished\"}")).hasStatusOk();
        assertThat(patch(classId, "{\"status\":\"finished\"}")).hasStatusOk();
        assertThat(patch(classId, "{\"status\":\"archived\"}")).hasStatusOk();
        assertThat(patch(classId, "{\"name\":\"이름만 바꿈\"}")).hasStatusOk();

        List<Map<String, Object>> changes = classAudits(classId, "CLASS_STATUS_CHANGE");
        assertThat(changes).hasSize(2);
        assertThat(detail(changes.get(0), "$.from")).isEqualTo("active");
        assertThat(detail(changes.get(0), "$.to")).isEqualTo("finished");
        assertThat(detail(changes.get(1), "$.from")).isEqualTo("finished");
        assertThat(detail(changes.get(1), "$.to")).isEqualTo("archived");
        assertThat(detail(changes.get(1), "$.role")).isEqualTo("admin");
        assertThat(classAudits(classId))
                .extracting(r -> r.get("action"))
                .containsExactly("CLASS_CREATE", "CLASS_STATUS_CHANGE", "CLASS_STATUS_CHANGE");
    }

    // 교사 계정

    @Test
    void 교사_계정을_만들거나_classIds를_바꾸면_바뀐_반마다_한_건() {
        long class1 = data.clazz(academyId, "L2-B1", "1반", TestData.uniqueAccessCode(), "active");
        long class2 = data.clazz(academyId, "L2-B1", "2반", TestData.uniqueAccessCode(), "active");
        long class3 = data.clazz(academyId, "L2-B1", "3반", TestData.uniqueAccessCode(), "active");

        MvcTestResult created = send(mvc.post().uri("/api/v1/admin/teachers"), newTeacher(class1, class2));
        assertThat(created).hasStatus(201);
        long newTeacher = ((Number) JsonPath.read(body(created), "$.id")).longValue();

        assertThat(classAudits(class1, "CLASS_TEACHERS_CHANGE")).hasSize(1);
        assertThat(detail(classAudits(class1, "CLASS_TEACHERS_CHANGE").get(0), "$.added"))
                .isEqualTo(List.of((int) newTeacher));
        assertThat(classAudits(class2, "CLASS_TEACHERS_CHANGE")).hasSize(1);
        assertThat(classAudits(class3, "CLASS_TEACHERS_CHANGE")).isEmpty();

        assertThat(send(
                        mvc.patch().uri("/api/v1/admin/teachers/" + newTeacher),
                        "{\"classIds\":[" + class2 + "," + class3 + "]}"))
                .hasStatusOk();

        List<Map<String, Object>> class1Changes = classAudits(class1, "CLASS_TEACHERS_CHANGE");
        assertThat(class1Changes).hasSize(2);
        assertThat(detail(class1Changes.get(1), "$.removed")).isEqualTo(List.of((int) newTeacher));
        assertThat(detail(class1Changes.get(1), "$.added")).isEqualTo(List.of());
        assertThat(detail(class1Changes.get(1), "$.role")).isEqualTo("admin");
        assertThat(classAudits(class2, "CLASS_TEACHERS_CHANGE")).as("바뀌지 않은 반").hasSize(1);
        assertThat(classAudits(class3, "CLASS_TEACHERS_CHANGE")).hasSize(1);
    }

    // 명단 가져오기

    @Test
    void 명단_가져오기의_새_반도_CLASS_CREATE_한_건_role은_admin() {
        MvcTestResult result = send(
                mvc.post().uri("/api/v1/admin/roster-imports"),
                "{\"classes\":[{\"newClass\":{\"name\":\"가져온 반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\","
                        + "\"weekdays\":[2,4],\"teacherIds\":[" + teacherA + "]},\"students\":[{\"name\":\"가나\"}]}]}");
        assertThat(result).hasStatus(201);
        long classId = ((Number) JsonPath.read(body(result), "$.classes[0].classId")).longValue();

        List<Map<String, Object>> rows = classAudits(classId);
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("CLASS_CREATE");
        assertThat(detail(rows.get(0), "$.teacherIds")).isEqualTo(List.of((int) teacherA));
        assertThat(detail(rows.get(0), "$.role")).isEqualTo("admin");
        assertThat(rows.get(0)).containsEntry("actor_id", adminId);
    }

    private long createClass(String teacherIds) {
        MvcTestResult result = send(
                mvc.post().uri("/api/v1/admin/classes"),
                "{\"name\":\"감사 반\",\"bookCode\":\"L2-B1\",\"startDate\":\"2026-11-09\",\"weekdays\":[1,3],"
                        + "\"teacherIds\":" + teacherIds + "}");
        assertThat(result).hasStatus(201);
        return ((Number) JsonPath.read(body(result), "$.id")).longValue();
    }

    private MvcTestResult patch(long classId, String body) {
        return send(mvc.patch().uri("/api/v1/admin/classes/" + classId), body);
    }

    private MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request, String body) {
        return request.cookie(adminCookies())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private Cookie[] adminCookies() {
        return new Cookie[] {cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf()};
    }

    private static String newTeacher(long... classIds) {
        StringBuilder ids = new StringBuilder();
        for (long id : classIds) {
            ids.append(ids.isEmpty() ? "" : ",").append(id);
        }
        return "{\"name\":\"새교사\",\"loginId\":\"audit.teacher\",\"password\":\"teacher-pass-1\",\"role\":\"teacher\","
                + "\"classIds\":[" + ids + "]}";
    }

    /** 그 반 대상 반 감사(CLASS_*)만, 기록 순 */
    private List<Map<String, Object>> classAudits(long classId) {
        entityManager.flush();
        return jdbc.queryForList(
                "select actor_id, action, target_type, detail from audit_log where academy_id = ? and target_type ="
                        + " 'class' and target_id = ? and action like 'CLASS\\_%' order by id",
                academyId, classId);
    }

    private List<Map<String, Object>> classAudits(long classId, String action) {
        return classAudits(classId).stream()
                .filter(r -> action.equals(r.get("action")))
                .toList();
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
