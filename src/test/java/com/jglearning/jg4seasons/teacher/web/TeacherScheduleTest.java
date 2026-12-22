package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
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
 * 4.5~4.7 교사 진도표(T-06, ADR 0030). 오늘 = 서울 2026-11-10(화). 반 L2-B1(교사 담당, 수업 요일 화·목). 진도표: 1 L2-B1-01 11-05(목) · 2 L2-B1-02
 * 11-10(오늘) · 3 L2-B1-03 11-12(목).
 */
@IntegrationTest
@Transactional
class TeacherScheduleTest {

    static final Instant NOON_KST = Instant.parse("2026-11-10T03:00:00Z");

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
    long teacherId;
    long classId;

    static LocalDate d(int day) {
        return LocalDate.of(2026, 11, day);
    }

    @BeforeEach
    void setUp() {
        clock.set(NOON_KST);
        data = new TestData(jdbc);
        academyId = data.academy("진도표 학원");
        teacherId = data.staff(academyId, "김교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "담당 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
        data.session(classId, 1, "L2-B1-01", d(5), "scheduled");
        data.session(classId, 2, "L2-B1-02", d(10), "scheduled");
        data.session(classId, 3, "L2-B1-03", d(12), "scheduled");
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private MvcTestResult sessions(long actorId, UserRole role, long actorAcademy, long inClass) {
        return mvc.get()
                .uri("/api/v1/teacher/classes/" + inClass + "/sessions")
                .cookie(cookies.access(actorId, role, actorAcademy))
                .exchange();
    }

    private MvcTestResult sessions() {
        return sessions(teacherId, UserRole.TEACHER, academyId, classId);
    }

    private MvcTestResult write(
            HttpMethod method, long actorId, UserRole role, long actorAcademy, long inClass, String path, String body) {
        return mvc.method(method)
                .uri("/api/v1/teacher/classes/" + inClass + "/sessions/" + path)
                .cookie(cookies.access(actorId, role, actorAcademy), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult cancel(int seq, String body) {
        return write(HttpMethod.POST, teacherId, UserRole.TEACHER, academyId, classId, seq + "/cancel", body);
    }

    private MvcTestResult update(int seq, String body) {
        return write(HttpMethod.PATCH, teacherId, UserRole.TEACHER, academyId, classId, String.valueOf(seq), body);
    }

    private MvcTestResult studentLesson(long studentId, String code) {
        return mvc.get()
                .uri("/api/v1/student/lessons/" + code)
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }

    /** DB의 진도표(seq 순): "seq 코드 날짜 상태 메모" */
    private List<String> rows() {
        return jdbc.query(
                "select s.seq, l.code, s.scheduled_date, s.status, s.note from class_session s"
                        + " join lesson l on l.id = s.lesson_id where s.class_id = ? order by s.seq",
                (rs, i) -> rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getString(4) + " "
                        + rs.getString(5),
                classId);
    }

    private static void assertValidation(MvcTestResult result, String field) {
        assertThat(result).hasStatus(400);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo(field);
    }

    private static Map<String, Object> item(int seq, String code, String date, String status, String note) {
        // 교재 묶음(#177): 이 파일의 회차는 01~03이라 모두 묶음 1. 묶음이 갈리는 장면은 StartLessonTeacherTest
        Map<String, Object> lesson = Map.of(
                "code",
                code,
                "title",
                "Reading Day " + Integer.parseInt(code.substring(6)),
                "module",
                1,
                "groupLabel",
                "겨울 1");
        Map<String, Object> item = new HashMap<>();
        item.put("seq", seq);
        item.put("lesson", lesson);
        item.put("scheduledDate", date);
        item.put("status", status);
        item.put("note", note);
        return item;
    }

    @Test
    void 진도표는_휴강_행을_포함해_seq_순() {
        jdbc.update(
                "update class_session set status = 'cancelled', note = '내신 휴강' where class_id = ? and seq = 2",
                classId);
        data.session(classId, 4, "L2-B1-02", d(17), "scheduled");

        MvcTestResult result = sessions();

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items")
                .isEqualTo(List.of(
                        item(1, "L2-B1-01", "2026-11-05", "done", null),
                        item(2, "L2-B1-02", "2026-11-10", "cancelled", "내신 휴강"),
                        item(3, "L2-B1-03", "2026-11-12", "scheduled", null),
                        item(4, "L2-B1-02", "2026-11-17", "scheduled", null)));
    }

    // 응답 상태: done = 학원 날짜로 오늘 이전(응답 때 계산, DB에 쓰지 않음 — 이슈 #45)

    @Test
    void 지난_수업은_done_오늘_수업은_scheduled() {
        assertThat(sessions())
                .bodyJson()
                .extractingPath("$.items[*].status")
                .isEqualTo(List.of("done", "scheduled", "scheduled"));
        assertThat(rows())
                .as("DB는 그대로")
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-10 scheduled null",
                        "3 L2-B1-03 2026-11-12 scheduled null");
    }

    @Test
    void 지난_휴강은_cancelled() {
        jdbc.update("update class_session set status = 'cancelled' where class_id = ? and seq = 1", classId);

        assertThat(sessions())
                .bodyJson()
                .extractingPath("$.items[*].status")
                .isEqualTo(List.of("cancelled", "scheduled", "scheduled"));
    }

    @Test
    void done_판정은_학원_날짜_자정이_기준() {
        // KST 11-11 00:10 = UTC 11-10 15:10. 학원 날짜로는 11-10 행이 어제 — UTC 날짜로 판정하면 오늘이라 scheduled가 된다
        clock.set(Instant.parse("2026-11-10T15:10:00Z"));

        assertThat(sessions())
                .bodyJson()
                .extractingPath("$.items[*].status")
                .isEqualTo(List.of("done", "done", "scheduled"));
    }

    @Test
    void 편집_응답의_done은_DB에_쓰지_않는다() {
        MvcTestResult result = cancel(3, "{\"shiftFollowing\":true}");

        assertThat(result).bodyJson().extractingPath("$.items[0].status").isEqualTo("done");
        assertThat(rows()).first().isEqualTo("1 L2-B1-01 2026-11-05 scheduled null");
    }

    // 4.7 휴강

    @Test
    void 오늘_수업을_휴강하고_밀면_학생은_다음_수업일에_연다() {
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        assertThat(studentLesson(studentId, "L2-B1-02")).as("휴강 전 오늘 회차").hasStatusOk();

        MvcTestResult result = cancel(2, "{\"note\":\"체험학습\",\"shiftFollowing\":true}");

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items")
                .isEqualTo(List.of(
                        item(1, "L2-B1-01", "2026-11-05", "done", null),
                        item(2, "L2-B1-02", "2026-11-10", "cancelled", "체험학습"),
                        item(3, "L2-B1-02", "2026-11-12", "scheduled", null),
                        item(4, "L2-B1-03", "2026-11-17", "scheduled", null)));
        assertThat(rows())
                .as("응답 = DB")
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-10 cancelled 체험학습",
                        "3 L2-B1-02 2026-11-12 scheduled null",
                        "4 L2-B1-03 2026-11-17 scheduled null");

        MvcTestResult today = studentLesson(studentId, "L2-B1-02");
        assertThat(today).as("오늘은 잠김").hasStatus(423);
        assertThat(today).bodyJson().extractingPath("$.code").isEqualTo("LESSON_LOCKED");
        clock.set(Instant.parse("2026-11-12T03:00:00Z"));
        assertThat(studentLesson(studentId, "L2-B1-02")).as("다음 수업일에 열림").hasStatusOk();
    }

    @Test
    void 밀지_않는_휴강은_그_회차를_건너뛴다() {
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);

        assertThat(cancel(2, "{\"shiftFollowing\":false}")).hasStatusOk();

        assertThat(rows())
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-10 cancelled null",
                        "3 L2-B1-03 2026-11-12 scheduled null");
        clock.set(Instant.parse("2026-11-20T03:00:00Z"));
        assertThat(studentLesson(studentId, "L2-B1-02")).as("휴강 행만 남은 회차").hasStatus(423);
    }

    @Test
    void 이미_휴강한_행은_그대로_200() {
        assertThat(cancel(2, "{\"note\":\"체험학습\",\"shiftFollowing\":true}")).hasStatusOk();
        List<String> before = rows();
        assertThat(before).as("첫 휴강 반영").hasSize(4).contains("2 L2-B1-02 2026-11-10 cancelled 체험학습");

        assertThat(cancel(2, "{\"note\":\"다른 메모\",\"shiftFollowing\":true}")).hasStatusOk();

        assertThat(rows()).isEqualTo(before);
    }

    @Test
    void 지난_수업도_휴강하고_뒤로_민다() {
        assertThat(cancel(1, "{\"shiftFollowing\":true}")).hasStatusOk();

        assertThat(rows())
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 cancelled null",
                        "2 L2-B1-01 2026-11-10 scheduled null",
                        "3 L2-B1-02 2026-11-12 scheduled null",
                        "4 L2-B1-03 2026-11-17 scheduled null");
    }

    @Test
    void 지난_수업_날짜를_다른_지난_날짜로() {
        assertThat(update(1, "{\"scheduledDate\":\"2026-11-03\"}")).hasStatusOk();

        assertThat(rows()).first().isEqualTo("1 L2-B1-01 2026-11-03 scheduled null");
    }

    @Test
    void 새_날짜가_오늘_이전이어도_순서만_맞으면_된다() {
        assertThat(update(2, "{\"scheduledDate\":\"2026-11-06\"}")).hasStatusOk();

        assertThat(rows()).element(1).isEqualTo("2 L2-B1-02 2026-11-06 scheduled null");
    }

    @Test
    void 반_시작일보다_앞_날짜는_400() {
        // 반 시작일 11-01(TestData.clazz). 첫 행은 앞 수업 행이 없어 이 하한만 걸린다 — 밀기를 켜도 마찬가지
        MvcTestResult before = update(1, "{\"scheduledDate\":\"2026-10-31\",\"shiftFollowing\":true}");
        assertValidation(before, "scheduledDate");
        assertThat(before)
                .bodyJson()
                .extractingPath("$.errors[0].message")
                .as("진도표 응답에 시작일이 없어 문구로 알림")
                .isEqualTo("반 시작일(2026-11-01)보다 앞 날짜는 고를 수 없어요");
        assertThat(update(1, "{\"scheduledDate\":\"2026-11-01\"}")).as("시작일 당일").hasStatusOk();
    }

    @Test
    void 수정_폼이_원래_날짜와_메모를_함께_보내도_지난_행_메모가_바뀐다() {
        assertThat(update(1, "{\"scheduledDate\":\"2026-11-05\",\"note\":\"결석 많음\"}"))
                .hasStatusOk();

        assertThat(rows()).first().isEqualTo("1 L2-B1-01 2026-11-05 scheduled 결석 많음");
    }

    @Test
    void 편집_응답의_status는_학원_날짜_자정이_기준() {
        // KST 11-11 00:10 = UTC 11-10 15:10. 학원 날짜로 11-10 행은 어제(done) — UTC 날짜로 계산하면 오늘(scheduled)
        clock.set(Instant.parse("2026-11-10T15:10:00Z"));

        MvcTestResult result = update(2, "{\"note\":\"결석 많음\"}");

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[*].status")
                .asArray()
                .containsExactly("done", "done", "scheduled");
    }

    // 지난 수업 편집의 영향(ADR 0049)

    @Test
    void 지난_수업을_미래로_옮기면_그날까지_잠기고_진도는_남는다() {
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        jdbc.update(
                "insert into lesson_progress (student_id, lesson_id, status, required_done, required_total)"
                        + " values (?, ?, 'in_progress', 1, 6)",
                studentId,
                data.lessonId("L2-B1-01"));
        assertThat(studentLesson(studentId, "L2-B1-01"))
                .bodyJson()
                .extractingPath("$.completion.status")
                .isEqualTo("in_progress");

        // 뒤 수업(오늘 11-10)보다 뒤로 가므로 밀기 필수 — 오늘 회차도 함께 미래로
        assertThat(update(1, "{\"scheduledDate\":\"2026-11-17\",\"shiftFollowing\":true}"))
                .hasStatusOk();

        assertThat(rows())
                .containsExactly(
                        "1 L2-B1-01 2026-11-17 scheduled null",
                        "2 L2-B1-02 2026-11-19 scheduled null",
                        "3 L2-B1-03 2026-11-24 scheduled null");
        assertThat(studentLesson(studentId, "L2-B1-01")).hasStatus(423);
        assertThat(studentLesson(studentId, "L2-B1-02")).as("오늘 회차였음").hasStatus(423);

        clock.set(Instant.parse("2026-11-17T03:00:00Z"));
        MvcTestResult reopened = studentLesson(studentId, "L2-B1-01");
        assertThat(reopened).hasStatusOk();
        assertThat(reopened)
                .bodyJson()
                .extractingPath("$.completion.status")
                .as("옮기기 전 진도 그대로")
                .isEqualTo("in_progress");
    }

    @Test
    void 지난_수업을_밀며_휴강하면_지난_뒤_회차도_한_칸씩_밀린다() {
        // 오늘 11-13(금): 11-05·11-10·11-12 모두 지난 행
        clock.set(Instant.parse("2026-11-13T03:00:00Z"));
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);

        assertThat(cancel(1, "{\"shiftFollowing\":true}")).hasStatusOk();

        assertThat(rows())
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 cancelled null",
                        "2 L2-B1-01 2026-11-10 scheduled null",
                        "3 L2-B1-02 2026-11-12 scheduled null",
                        "4 L2-B1-03 2026-11-17 scheduled null");
        assertThat(studentLesson(studentId, "L2-B1-01")).hasStatusOk();
        assertThat(studentLesson(studentId, "L2-B1-02")).hasStatusOk();
        assertThat(studentLesson(studentId, "L2-B1-03"))
                .as("지난 행(11-12)이던 회차가 11-17로 밀려 다시 잠김")
                .hasStatus(423);
    }

    @Test
    void 과거로_당기며_밀면_아직_안_한_회차가_열린다() {
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        assertThat(studentLesson(studentId, "L2-B1-03")).as("11-12 수업 — 아직 잠김").hasStatus(423);

        assertThat(update(2, "{\"scheduledDate\":\"2026-11-06\",\"shiftFollowing\":true}"))
                .hasStatusOk();

        assertThat(rows())
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-06 scheduled null",
                        "3 L2-B1-03 2026-11-10 scheduled null");
        assertThat(studentLesson(studentId, "L2-B1-03"))
                .as("오늘로 당겨져 열림(ADR 0049)")
                .hasStatusOk();
    }

    @Test
    void 휴강한_지난_회차는_밀린_수업에서_빠진다() {
        long studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        String cell = "$.cells['" + studentId + "']";
        MvcTestResult before = mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + "/matrix")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();
        assertThat(before)
                .bodyJson()
                .extractingPath(cell + "['L2-B1-01'].overdue")
                .isEqualTo(true);

        assertThat(cancel(1, "{\"shiftFollowing\":false}")).hasStatusOk();

        MvcTestResult after = mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + "/matrix")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();
        assertThat(after).bodyJson().extractingPath(cell).asMap().doesNotContainKey("L2-B1-01");
    }

    // 4.6 날짜·메모 변경

    @Test
    void 날짜를_바꾸면_응답과_DB에_반영된다() {
        MvcTestResult moved = update(3, "{\"scheduledDate\":\"2026-11-13\"}");
        assertThat(moved).bodyJson().extractingPath("$.items[2].scheduledDate").isEqualTo("2026-11-13");
        assertThat(moved)
                .bodyJson()
                .extractingPath("$.items[*].status")
                .as("4.6 응답도 지난 행 done")
                .isEqualTo(List.of("done", "scheduled", "scheduled"));

        assertThat(update(2, "{\"scheduledDate\":\"2026-11-11\",\"shiftFollowing\":true}"))
                .hasStatusOk();
        assertThat(rows())
                .as("뒤 수업은 새 날짜의 다음 수업일(목)부터")
                .containsExactly(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-11 scheduled null",
                        "3 L2-B1-03 2026-11-12 scheduled null");
    }

    @Test
    void 날짜_순서를_어기면_400() {
        assertValidation(update(3, "{\"scheduledDate\":\"2026-11-10\"}"), "scheduledDate");
        assertValidation(update(2, "{\"scheduledDate\":\"2026-11-12\"}"), "scheduledDate");
        assertValidation(update(2, "{\"scheduledDate\":\"2026-11-05\"}"), "scheduledDate");
        // @Transactional 테스트라 예외 전에 쓴 내용도 보인다 — 행 수가 아니라 내용 전체로 "바뀐 것 없음"을 본다
        assertThat(rows())
                .as("바뀐 것 없음")
                .isEqualTo(List.of(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-10 scheduled null",
                        "3 L2-B1-03 2026-11-12 scheduled null"));
    }

    @Test
    void 쓰기도_범위_밖이면_404() {
        long otherAcademy = data.academy("다른 학원");
        long otherTeacher = data.staff(otherAcademy, "다른 교사", "teacher");
        long notMine = data.staff(academyId, "옆 반 교사", "teacher");
        String body = "{\"shiftFollowing\":true}";

        assertNotFound(
                write(HttpMethod.POST, otherTeacher, UserRole.TEACHER, otherAcademy, classId, "2/cancel", body),
                "다른 학원 교사");
        assertNotFound(
                write(HttpMethod.POST, notMine, UserRole.TEACHER, academyId, classId, "2/cancel", body), "담당 아닌 교사");
        assertNotFound(cancel(99, body), "없는 행");
        assertNotFound(update(99, "{\"note\":\"a\"}"), "없는 행");
        // @Transactional 테스트라 예외 전에 쓴 내용도 보인다 — 행 수가 아니라 내용 전체로 "바뀐 것 없음"을 본다
        assertThat(rows())
                .as("바뀐 것 없음")
                .isEqualTo(List.of(
                        "1 L2-B1-01 2026-11-05 scheduled null",
                        "2 L2-B1-02 2026-11-10 scheduled null",
                        "3 L2-B1-03 2026-11-12 scheduled null"));
    }

    @Test
    void 관리자는_담당_아닌_반도_휴강한다() {
        long adminId = data.staff(academyId, "관리자", "admin");

        assertThat(write(
                        HttpMethod.POST,
                        adminId,
                        UserRole.ADMIN,
                        academyId,
                        classId,
                        "3/cancel",
                        "{\"shiftFollowing\":true}"))
                .hasStatusOk();
    }

    @Test
    void 관리자는_담당이_아니어도_200() {
        long adminId = data.staff(academyId, "관리자", "admin");

        assertThat(sessions(adminId, UserRole.ADMIN, academyId, classId)).hasStatusOk();
    }

    @Test
    void 비활성_교사는_401() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", teacherId);

        assertThat(sessions()).hasStatus(401);
    }

    @Test
    void 범위_밖이면_404() {
        long otherAcademy = data.academy("다른 학원");
        long otherTeacher = data.staff(otherAcademy, "다른 교사", "teacher");
        long notMine = data.staff(academyId, "옆 반 교사", "teacher");

        assertNotFound(sessions(otherTeacher, UserRole.TEACHER, otherAcademy, classId), "다른 학원 교사");
        assertNotFound(sessions(notMine, UserRole.TEACHER, academyId, classId), "담당 아닌 교사");
        assertNotFound(sessions(teacherId, UserRole.TEACHER, academyId, 999_999_999L), "없는 반");
    }

    static void assertNotFound(MvcTestResult result, String why) {
        assertThat(result).as(why).hasStatus(404);
        assertThat(result).as(why).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
    }
}
