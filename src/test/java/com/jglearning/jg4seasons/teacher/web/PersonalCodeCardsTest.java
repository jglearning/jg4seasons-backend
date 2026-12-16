package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.PersonalCodeHasher;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.NewStudent;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 반 개인 코드 카드 다시 보기(ADR 0054, AUTH-05·ADM-02·TCH-06): 관리자 {@code GET /admin/classes/{id}/students/personal-codes}, 교사 {@code GET
 * /teacher/classes/{classId}/students/personal-codes}. 재발급 없이 지금 코드를 보여 주고, 다시 볼 수 없는 학생만 null.
 */
@IntegrationTest
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class PersonalCodeCardsTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StudentAccounts students;

    @Autowired
    PersonalCodeHasher hasher;

    @Autowired
    EntityManager em;

    TestData data;
    long academyId;
    long otherAcademyId;
    long adminId;
    long teacherId;
    long taughtClass;
    long otherClass;
    long endedClass;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("카드 보기 학원");
        otherAcademyId = data.academy("다른 카드 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        teacherId = data.staff(academyId, "김교사", "teacher");
        taughtClass = data.clazz(academyId, "L2-B1", "담당 반", TestData.uniqueAccessCode(), "active");
        otherClass = data.clazz(academyId, "L2-B1", "남의 반", TestData.uniqueAccessCode(), "active");
        endedClass = data.clazz(academyId, "L2-B1", "끝난 반", TestData.uniqueAccessCode(), "finished");
        data.assignTeacher(taughtClass, teacherId);
        data.assignTeacher(endedClass, teacherId);
    }

    private IssuedCode student(long academy, long classId, String name, String code) {
        IssuedCode issued = students.create(academy, List.of(new NewStudent(name, null, null, code)))
                .get(0);
        em.flush();
        data.enroll(classId, issued.studentId());
        return issued;
    }

    private MvcTestResult adminView(long classId) {
        return view("/api/v1/admin/classes/" + classId + "/students/personal-codes", adminId, UserRole.ADMIN);
    }

    private MvcTestResult teacherView(long classId) {
        return view("/api/v1/teacher/classes/" + classId + "/students/personal-codes", teacherId, UserRole.TEACHER);
    }

    private MvcTestResult view(String uri, long actorId, UserRole role) {
        em.flush();
        em.clear();
        return mvc.get()
                .uri(uri)
                .cookie(cookies.access(actorId, role, academyId))
                .exchange();
    }

    private static Object read(MvcTestResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private List<Map<String, Object>> auditRows() {
        return jdbc.queryForList(
                "select actor_id, action, target_type, target_id, detail from audit_log"
                        + " where academy_id = ? and action = 'PERSONAL_CODE_VIEW'",
                academyId);
    }

    // 관리자

    @Test
    void 관리자는_반_학생의_지금_코드를_이름_순으로_본다() throws Exception {
        IssuedCode b = student(academyId, taughtClass, "다라", "0420");
        IssuedCode a = student(academyId, taughtClass, "가나", "1357");

        MvcTestResult result = adminView(taughtClass);

        assertThat(result).hasStatusOk();
        assertThat(read(result, "$.items[*].name")).isEqualTo(List.of("가나", "다라"));
        assertThat(read(result, "$.items[*].id")).isEqualTo(List.of((int) a.studentId(), (int) b.studentId()));
        assertThat(read(result, "$.items[*].personalCode")).isEqualTo(List.of("1357", "0420"));
    }

    @Test
    void 보기는_재발급하지_않아_코드와_로그인이_그대로() throws Exception {
        IssuedCode a = student(academyId, taughtClass, "가나", "0420");
        String before = identifier(a.studentId());

        adminView(taughtClass);
        MvcTestResult again = adminView(taughtClass);

        assertThat(read(again, "$.items[0].personalCode")).isEqualTo("0420");
        assertThat(identifier(a.studentId())).isEqualTo(before);
    }

    @Test
    void 퇴원생과_다른_반으로_옮긴_학생은_빠진다() throws Exception {
        IssuedCode stay = student(academyId, taughtClass, "가나", "1111");
        IssuedCode withdrawn = student(academyId, taughtClass, "다라", "2222");
        IssuedCode moved = student(academyId, taughtClass, "마바", "3333");
        data.leave(taughtClass, withdrawn.studentId());
        jdbc.update("update `user` set status = 'inactive' where id = ?", withdrawn.studentId());
        data.leave(taughtClass, moved.studentId());
        data.enroll(otherClass, moved.studentId());

        MvcTestResult result = adminView(taughtClass);

        assertThat(read(result, "$.items[*].id")).isEqualTo(List.of((int) stay.studentId()));
    }

    @Test
    void 반에_다른_학원_학생이_섞여_있어도_빠진다() throws Exception {
        IssuedCode mine = student(academyId, taughtClass, "가나", "1111");
        student(otherAcademyId, taughtClass, "다라", "2222"); // 데이터 오류: 다른 학원 학생의 소속

        MvcTestResult result = adminView(taughtClass);

        assertThat(read(result, "$.items[*].id")).isEqualTo(List.of((int) mine.studentId()));
    }

    @Test
    void 관리자는_끝난_반도_본다() throws Exception {
        student(academyId, endedClass, "가나", "1111");

        assertThat(adminView(endedClass)).hasStatusOk();
    }

    @Test
    void 관리자에게_다른_학원_반은_404() {
        long foreign = data.clazz(otherAcademyId, "L2-B1", "남의 학원 반", TestData.uniqueAccessCode(), "active");

        assertThat(adminView(foreign)).hasStatus(404);
        assertThat(auditRows()).isEmpty();
    }

    @Test
    void 다시_볼_수_없는_학생만_null이고_나머지는_그대로_200(CapturedOutput output) throws Exception {
        IssuedCode fine = student(academyId, taughtClass, "가", "1111");
        IssuedCode hashOnly = student(academyId, taughtClass, "나", "2222");
        IssuedCode hashChanged = student(academyId, taughtClass, "다", "3333");
        IssuedCode tampered = student(academyId, taughtClass, "라", "4444");
        IssuedCode unknownVersion = student(academyId, taughtClass, "마", "5555");
        long noIdentity = data.student(academyId, "바");
        data.enroll(taughtClass, noIdentity);
        update("code_cipher = null, code_key_version = null", hashOnly.studentId());
        jdbc.update(
                "update auth_identity set identifier = ? where user_id = ? and provider = 'personal_code'",
                hasher.hash(academyId, "9999"),
                hashChanged.studentId());
        jdbc.update(
                "update auth_identity set code_cipher = ? where user_id = ? and provider = 'personal_code'",
                new byte[32],
                tampered.studentId());
        update("code_key_version = 9", unknownVersion.studentId());

        MvcTestResult result = adminView(taughtClass);

        assertThat(result).hasStatusOk();
        assertThat(read(result, "$.items[*].personalCode"))
                .isEqualTo(java.util.Arrays.asList("1111", null, null, null, null, null));
        String prefix = "academyId=" + academyId + " studentId=";
        assertThat(output.getOut())
                .contains(prefix + hashOnly.studentId() + " reason=MISSING")
                .contains(prefix + hashChanged.studentId() + " reason=HASH_MISMATCH")
                .contains(prefix + tampered.studentId() + " reason=TAMPERED")
                .contains(prefix + unknownVersion.studentId() + " reason=UNKNOWN_KEY_VERSION")
                .contains(prefix + noIdentity + " reason=NO_IDENTITY");
        // 키 설정 문제로 보이는 이유(TAMPERED·UNKNOWN_KEY_VERSION)는 요청당 ERROR 한 줄로 따로 알린다(리뷰 2)
        assertThat(output.getOut())
                .containsPattern("ERROR.*personal code view: academyId=" + academyId
                        + " unreadable=5 of 6 .*TAMPERED=1.*UNKNOWN_KEY_VERSION=1");
        // 복호화에 성공한 평문(HASH_MISMATCH의 3333 포함)이 어느 로그 줄에도 없다
        List<String> viewLines = output.getOut()
                .lines()
                .filter(line -> line.contains("personal code view"))
                // 시각·스레드·id 숫자가 우연히 겹치지 않게 메시지만, id 값은 빼고 본다
                .map(line -> line.substring(line.indexOf("personal code view")).replaceAll("\\w+Id=\\d+", ""))
                .toList();
        assertThat(viewLines).hasSizeGreaterThanOrEqualTo(6);
        assertThat(viewLines)
                .noneMatch(line -> line.contains("1111")
                        || line.contains("2222")
                        || line.contains("3333")
                        || line.contains("4444")
                        || line.contains("5555"));
        assertThat(fine.studentId()).isPositive();
    }

    @Test
    void 조회마다_감사_한_건_번호_없이() throws Exception {
        student(academyId, taughtClass, "가나", "0420");
        student(academyId, taughtClass, "다라", "1357");

        adminView(taughtClass);

        List<Map<String, Object>> rows = auditRows();
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(((Number) row.get("actor_id")).longValue()).isEqualTo(adminId);
        assertThat(row.get("target_type")).isEqualTo("class");
        assertThat(((Number) row.get("target_id")).longValue()).isEqualTo(taughtClass);
        String detail = (String) row.get("detail");
        assertThat(JsonPath.<Integer>read(detail, "$.count")).isEqualTo(2);
        assertThat(JsonPath.<String>read(detail, "$.via")).isEqualTo("admin");
        assertThat(detail).doesNotContain("0420").doesNotContain("1357");
    }

    @Test
    void 응답은_캐시하지_않는다() {
        student(academyId, taughtClass, "가나", "0420");

        // 핸들러가 직접 붙인 값과 정확히 같아야 한다(#160). 보안 기본 헤더는 "no-cache, no-store, max-age=0, must-revalidate"라
        // 핸들러 지정이 빠지면 이 단언이 실패하고, 보안 기본 캐시 헤더를 꺼도 핸들러 값은 남는다
        assertThat(adminView(taughtClass).getResponse().getHeaders("Cache-Control"))
                .containsExactly("no-store");
        assertThat(teacherView(taughtClass).getResponse().getHeaders("Cache-Control"))
                .containsExactly("no-store");
    }

    @Test
    void 교사는_관리자_경로로_담당_진행_중_반_카드를_보고_학생은_둘_다_403() {
        long studentId = student(academyId, taughtClass, "가나", "0420").studentId();

        // 교사에게 관리자 학생 경로를 열었다(ADR 0056) — 전에는 403
        assertThat(view(
                        "/api/v1/admin/classes/" + taughtClass + "/students/personal-codes",
                        teacherId,
                        UserRole.TEACHER))
                .hasStatusOk();
        assertThat(view(
                        "/api/v1/admin/classes/" + taughtClass + "/students/personal-codes",
                        studentId,
                        UserRole.STUDENT))
                .hasStatus(403);
        assertThat(view(
                        "/api/v1/teacher/classes/" + taughtClass + "/students/personal-codes",
                        studentId,
                        UserRole.STUDENT))
                .hasStatus(403);
    }

    @Test
    void 교사는_관리자_경로로_담당_아닌_반_카드_404() {
        student(academyId, otherClass, "다라", "1357");

        assertThat(view(
                        "/api/v1/admin/classes/" + otherClass + "/students/personal-codes",
                        teacherId,
                        UserRole.TEACHER))
                .hasStatus(404);
        assertThat(auditRows()).isEmpty();
    }

    @Test
    void 로그인하지_않으면_401() {
        assertThat(mvc.get()
                        .uri("/api/v1/teacher/classes/" + taughtClass + "/students/personal-codes")
                        .exchange())
                .hasStatus(401);
    }

    // 교사

    @Test
    void 교사는_진행_중인_담당_반을_보고_감사에_via_teacher() throws Exception {
        student(academyId, taughtClass, "가나", "0420");

        MvcTestResult result = teacherView(taughtClass);

        assertThat(result).hasStatusOk();
        assertThat(read(result, "$.items[0].personalCode")).isEqualTo("0420");
        List<Map<String, Object>> rows = auditRows();
        assertThat(rows).hasSize(1);
        assertThat(((Number) rows.get(0).get("actor_id")).longValue()).isEqualTo(teacherId);
        assertThat(JsonPath.<String>read((String) rows.get(0).get("detail"), "$.via"))
                .isEqualTo("teacher");
    }

    @Test
    void 교사에게_끝난_담당_반_담당_아닌_반_다른_학원_반은_404() {
        long foreign = data.clazz(otherAcademyId, "L2-B1", "남의 학원 반", TestData.uniqueAccessCode(), "active");
        student(academyId, endedClass, "가나", "1111");
        student(academyId, otherClass, "다라", "2222");

        assertThat(teacherView(endedClass)).hasStatus(404);
        assertThat(teacherView(otherClass)).hasStatus(404);
        assertThat(teacherView(foreign)).hasStatus(404);
        assertThat(auditRows()).isEmpty();
    }

    @Test
    void 관리자는_교사_경로로도_학원_안_반을_본다() {
        student(academyId, otherClass, "가나", "1111");

        assertThat(view("/api/v1/teacher/classes/" + otherClass + "/students/personal-codes", adminId, UserRole.ADMIN))
                .hasStatusOk();
    }

    @Test
    void 비활성_교사는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);

        assertThat(teacherView(taughtClass)).hasStatus(401);
    }

    private String identifier(long studentId) {
        return jdbc.queryForObject(
                "select identifier from auth_identity where user_id = ? and provider = 'personal_code'",
                String.class,
                studentId);
    }

    private void update(String set, long studentId) {
        jdbc.update("update auth_identity set " + set + " where user_id = ? and provider = 'personal_code'", studentId);
    }
}
