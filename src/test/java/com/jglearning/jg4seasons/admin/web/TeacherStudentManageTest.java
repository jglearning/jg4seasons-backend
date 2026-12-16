package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.NewStudent;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import jakarta.persistence.EntityManager;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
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
 * 교사의 학생 관리(ADR 0056): 관리자 학생 경로를 담당 반 안에서. 개인 코드 평문이 나가는 반 경로(등록·카드·여러 명 재발급)는 진행 중 담당 반만, 학생 경로(변경·이동)는
 * 지금 소속 반 중 담당 반이 있는 학생만. 범위 밖은 404이고 다른 검사(409)보다 먼저. 교사 행위자의 감사는 role=teacher
 */
@IntegrationTest
@Transactional
class TeacherStudentManageTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager entityManager;

    @Autowired
    StudentAccounts students;

    TestData data;
    long academyId;
    long adminId;
    long teacherA;
    long teacherB;
    long taughtClass;
    long endedClass;
    long otherClass;
    long taughtStudent;
    long otherStudent;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("교사 학생 관리 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherA = data.staff(academyId, "가교사", "teacher");
        teacherB = data.staff(academyId, "나교사", "teacher");
        taughtClass = data.clazz(academyId, "L2-B1", "가 반", TestData.uniqueAccessCode(), "active");
        endedClass = data.clazz(academyId, "L2-B1", "가 끝난 반", TestData.uniqueAccessCode(), "finished");
        otherClass = data.clazz(academyId, "L2-B1", "나 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(taughtClass, teacherA);
        data.assignTeacher(endedClass, teacherA);
        data.assignTeacher(otherClass, teacherB);
        taughtStudent = student(taughtClass, "가학생", "1357");
        otherStudent = student(otherClass, "나학생", "2468");
    }

    // 반 경로: 진행 중 담당 반

    @Test
    void 담당_진행_중_반은_목록_등록_카드_여러_명_재발급_200_감사_role_teacher() {
        assertThat(asA(get(classPath(taughtClass, "/students")))).hasStatusOk();
        assertThat(asA(post(classPath(taughtClass, "/students"), "{\"students\":[{\"name\":\"새학생\"}]}")))
                .hasStatus(201);
        assertThat(asA(get(classPath(taughtClass, "/students/personal-codes")))).hasStatusOk();
        assertThat(asA(post(
                        classPath(taughtClass, "/students/personal-codes/regenerate"),
                        "{\"studentIds\":[" + taughtStudent + "]}")))
                .hasStatusOk();

        assertRoleTeacher("PERSONAL_CODE_VIEW", teacherA);
        assertRoleTeacher("PERSONAL_CODE_REGENERATE", teacherA);
    }

    @Test
    void 담당_아닌_반은_목록_등록_카드_여러_명_재발급_404() {
        assertThat(asA(get(classPath(otherClass, "/students")))).hasStatus(404);
        assertThat(asA(post(classPath(otherClass, "/students"), "{\"students\":[{\"name\":\"새학생\"}]}")))
                .hasStatus(404);
        assertThat(asA(get(classPath(otherClass, "/students/personal-codes")))).hasStatus(404);
        assertThat(asA(post(
                        classPath(otherClass, "/students/personal-codes/regenerate"),
                        "{\"studentIds\":[" + otherStudent + "]}")))
                .hasStatus(404);
        assertThat(studentCount(otherClass)).isEqualTo(1);
    }

    @Test
    void 끝난_담당_반은_목록만_200_평문이_나가는_경로는_404_관리자는_200() {
        long ended = student(endedClass, "끝학생", "3579");

        assertThat(asA(get(classPath(endedClass, "/students")))).hasStatusOk();
        assertThat(asA(post(classPath(endedClass, "/students"), "{\"students\":[{\"name\":\"새학생\"}]}")))
                .hasStatus(404);
        assertThat(asA(get(classPath(endedClass, "/students/personal-codes")))).hasStatus(404);
        assertThat(asA(post(
                        classPath(endedClass, "/students/personal-codes/regenerate"),
                        "{\"studentIds\":[" + ended + "]}")))
                .hasStatus(404);

        assertThat(asAdmin(get(classPath(endedClass, "/students/personal-codes"))))
                .hasStatusOk();
    }

    @Test
    void 관리자_경로_카드와_교사_경로_카드는_같은_교사_같은_반에서_같은_상태() {
        assertThat(asA(get(classPath(taughtClass, "/students/personal-codes")))).hasStatusOk();
        assertThat(asA(get("/api/v1/teacher/classes/" + taughtClass + "/students/personal-codes")))
                .hasStatusOk();

        assertThat(asA(get(classPath(endedClass, "/students/personal-codes")))).hasStatus(404);
        assertThat(asA(get("/api/v1/teacher/classes/" + endedClass + "/students/personal-codes")))
                .hasStatus(404);
    }

    @Test
    void 다른_학원_반과_학생은_404() {
        long elsewhere = data.academy("다른 학원");
        long foreignClass = data.clazz(elsewhere, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");
        long foreignStudent = data.student(elsewhere, "다른학생");
        data.enroll(foreignClass, foreignStudent);

        assertThat(asA(get(classPath(foreignClass, "/students")))).hasStatus(404);
        assertThat(asA(patch("/api/v1/admin/students/" + foreignStudent, "{\"name\":\"바꿈\"}")))
                .hasStatus(404);
        assertThat(asA(post("/api/v1/admin/students/" + foreignStudent + "/move", toClass(taughtClass))))
                .hasStatus(404);
        assertThat(asA(post("/api/v1/admin/students/" + taughtStudent + "/move", toClass(foreignClass))))
                .hasStatus(404);
    }

    @Test
    void 다른_학원_반의_등록_카드_여러_명_재발급은_404_학생과_감사가_생기지_않는다() {
        long elsewhere = data.academy("다른 학원");
        long foreignClass = data.clazz(elsewhere, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");
        long foreignStudent = data.student(elsewhere, "다른학생");
        data.enroll(foreignClass, foreignStudent);

        assertThat(asA(post(classPath(foreignClass, "/students"), "{\"students\":[{\"name\":\"새학생\"}]}")))
                .hasStatus(404);
        assertThat(asA(get(classPath(foreignClass, "/students/personal-codes"))))
                .hasStatus(404);
        assertThat(asA(post(
                        classPath(foreignClass, "/students/personal-codes/regenerate"),
                        "{\"studentIds\":[" + foreignStudent + "]}")))
                .hasStatus(404);

        assertThat(studentCount(foreignClass)).isEqualTo(1);
        entityManager.flush();
        assertThat(jdbc.queryForObject(
                        "select count(*) from audit_log where academy_id in (?, ?)",
                        Integer.class,
                        academyId,
                        elsewhere))
                .isZero();
    }

    @Test
    void 비활성_교사의_남은_access는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherA);

        assertThat(asA(get(classPath(taughtClass, "/students")))).hasStatus(401);
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"name\":\"바꿈\"}")))
                .hasStatus(401);
    }

    // 검사 순서: 범위(404)가 먼저

    @Test
    void 담당_아닌_퇴원_학생_이동은_409가_아닌_404() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", otherStudent);

        MvcTestResult result = asA(post("/api/v1/admin/students/" + otherStudent + "/move", toClass(taughtClass)));

        assertThat(result).hasStatus(404);
    }

    @Test
    void 담당_아닌_반에_이미_쓰는_번호로_등록은_409가_아닌_404() {
        MvcTestResult result = asA(post(
                classPath(otherClass, "/students"), "{\"students\":[{\"name\":\"새학생\",\"personalCode\":\"1357\"}]}"));

        assertThat(result).hasStatus(404);
    }

    // 학생 경로

    @Test
    void 담당_반_학생_변경은_200_다른_반_학생은_404() {
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"name\":\"바뀐이름\"}")))
                .hasStatusOk();
        assertThat(asA(patch("/api/v1/admin/students/" + otherStudent, "{\"name\":\"바뀐이름\"}")))
                .hasStatus(404);
        assertThat(jdbc.queryForObject("select name from `user` where id = ?", String.class, otherStudent))
                .isEqualTo("나학생");
    }

    @Test
    void 교사가_퇴원시키면_목록에서_빠지고_되살리기는_관리자만() {
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"status\":\"inactive\"}")))
                .hasStatusOk();

        assertRoleTeacher("STUDENT_DEACTIVATE", teacherA);
        assertThat(JsonPath.<List<Integer>>read(body(asA(get(classPath(taughtClass, "/students")))), "$.items[*].id"))
                .doesNotContain((int) taughtStudent);
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"name\":\"바꿈\"}")))
                .hasStatus(404);
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"status\":\"active\"}")))
                .hasStatus(404);
        assertThat(asAdmin(patch("/api/v1/admin/students/" + taughtStudent, "{\"status\":\"active\"}")))
                .hasStatusOk();
    }

    @Test
    void 두_반에_다니는_학생을_한_교사가_퇴원시키면_다른_교사의_반에서도_빠진다() {
        data.enroll(otherClass, taughtStudent);

        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"status\":\"inactive\"}")))
                .hasStatusOk();

        assertThat(JsonPath.<List<Integer>>read(body(asB(get(classPath(otherClass, "/students")))), "$.items[*].id"))
                .doesNotContain((int) taughtStudent);
        assertThat(asB(patch("/api/v1/admin/students/" + taughtStudent, "{\"name\":\"바꿈\"}")))
                .hasStatus(404);
    }

    @Test
    void 두_반에_다니는_학생을_한_교사가_이동시키면_다른_교사의_반에서도_빠진다() {
        data.enroll(otherClass, taughtStudent);
        long thirdClass = data.clazz(academyId, "L2-B1", "다 반", TestData.uniqueAccessCode(), "active");

        assertThat(asA(post("/api/v1/admin/students/" + taughtStudent + "/move", toClass(thirdClass))))
                .hasStatusOk();

        assertThat(JsonPath.<List<Integer>>read(body(asB(get(classPath(otherClass, "/students")))), "$.items[*].id"))
                .doesNotContain((int) taughtStudent);
        assertRoleTeacher("STUDENT_MOVE", teacherA);
        String detail = jdbc.queryForObject(
                "select detail from audit_log where academy_id = ? and action = 'STUDENT_MOVE'",
                String.class,
                academyId);
        assertThat(JsonPath.<List<Integer>>read(detail, "$.fromClassIds"))
                .containsExactlyInAnyOrder((int) taughtClass, (int) otherClass);
        assertThat(JsonPath.<Integer>read(detail, "$.toClassId")).isEqualTo((int) thirdClass);
    }

    @Test
    void 담당_학생을_담당_아닌_진행_중_반으로_이동하면_200_그_뒤_그_학생은_404() {
        assertThat(asA(post("/api/v1/admin/students/" + taughtStudent + "/move", toClass(otherClass))))
                .hasStatusOk();

        assertRoleTeacher("STUDENT_MOVE", teacherA);
        assertThat(asA(patch("/api/v1/admin/students/" + taughtStudent, "{\"name\":\"바꿈\"}")))
                .hasStatus(404);
    }

    @Test
    void 담당_아닌_반_학생_이동은_404() {
        assertThat(asA(post("/api/v1/admin/students/" + otherStudent + "/move", toClass(taughtClass))))
                .hasStatus(404);
    }

    // 찾기

    @Test
    void 찾기는_담당_반_학생만_다른_반에_같은_이름_51명이_있어도_나온다() {
        List<NewStudent> many = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            many.add(new NewStudent("가학생", null, null, null));
        }
        for (IssuedCode issued : students.create(academyId, many)) {
            data.enroll(otherClass, issued.studentId());
        }
        entityManager.flush();

        MvcTestResult result = asA(post("/api/v1/admin/students/search", "{\"name\":\"가학생\"}"));

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<Integer>>read(body(result), "$.items[*].id")).containsExactly((int) taughtStudent);
    }

    @Test
    void 담당_반이_없는_교사의_찾기는_빈_목록() {
        long idle = data.staff(academyId, "다교사", "teacher");

        MvcTestResult result = as(idle, UserRole.TEACHER, post("/api/v1/admin/students/search", "{\"name\":\"학생\"}"));

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<Object>>read(body(result), "$.items")).isEmpty();
    }

    private long student(long classId, String name, String code) {
        IssuedCode issued = students.create(academyId, List.of(new NewStudent(name, null, null, code)))
                .get(0);
        entityManager.flush();
        data.enroll(classId, issued.studentId());
        return issued.studentId();
    }

    private static String classPath(long classId, String rest) {
        return "/api/v1/admin/classes/" + classId + rest;
    }

    private static String toClass(long classId) {
        return "{\"toClassId\":" + classId + "}";
    }

    private MockMvcTester.MockMvcRequestBuilder get(String uri) {
        return mvc.get().uri(uri);
    }

    private MockMvcTester.MockMvcRequestBuilder post(String uri, String body) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockMvcTester.MockMvcRequestBuilder patch(String uri, String body) {
        return mvc.patch().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MvcTestResult asA(MockMvcTester.MockMvcRequestBuilder request) {
        return as(teacherA, UserRole.TEACHER, request);
    }

    private MvcTestResult asB(MockMvcTester.MockMvcRequestBuilder request) {
        return as(teacherB, UserRole.TEACHER, request);
    }

    private MvcTestResult asAdmin(MockMvcTester.MockMvcRequestBuilder request) {
        return as(adminId, UserRole.ADMIN, request);
    }

    private MvcTestResult as(long userId, UserRole role, MockMvcTester.MockMvcRequestBuilder request) {
        entityManager.flush();
        entityManager.clear();
        return request.cookie(cookies.access(userId, role, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange();
    }

    private int studentCount(long classId) {
        return jdbc.queryForObject(
                "select count(*) from enrollment where class_id = ? and left_at is null", Integer.class, classId);
    }

    /** 그 동작의 감사가 모두 이 교사·role=teacher */
    private void assertRoleTeacher(String action, long actorId) {
        entityManager.flush();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select actor_id, detail from audit_log where academy_id = ? and action = ?", academyId, action);
        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(row -> {
            assertThat(row).containsEntry("actor_id", actorId);
            assertThat(JsonPath.<String>read((String) row.get("detail"), "$.role"))
                    .isEqualTo("teacher");
        });
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
