package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.usage.UsageCounts;
import com.jglearning.jg4seasons.usage.UsageDayCounter;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
 * 미리보기 학생(ADR 0047, #112)은 교사·관리자 화면·사용량·사용권·운영자 목록에 나오지 않는다. 미리보기 학생이 오늘 회차를 완료하고 단어 학습·단어시험 제출까지 한
 * 상태에서, 일반 학생 둘(한 명만 조금 들음)만의 값과 같은지 본다. 막는 길은 둘 — 역할(student만 거르는 목록)과 소속 표(enrollment만 읽는 수).
 * 사용량 뷰가 DB 시각으로 오늘을 정해 시계를 DB에 맞춘다(UsageFlushTest와 같음).
 */
@IntegrationTest
@Transactional
class PreviewStudentHiddenTest {

    static final String CODE = "L2-B1-05";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    PreviewStudentService previews;

    @Autowired
    UsageDayCounter counter;

    TestData data;
    Instant now;
    LocalDate today;
    long academyId;
    long classId;
    long otherClassId;
    long teacherId;
    long adminId;
    long operatorId;
    long ga;
    long na;
    long previewId;
    Map<String, Long> tracks;

    @BeforeEach
    void setUp() {
        long secondsToNextDay = Objects.requireNonNull(jdbc.queryForObject(
                "select timestampdiff(second, utc_timestamp(),"
                        + " timestamp(date(utc_timestamp() + interval 9 hour)) - interval 9 hour + interval 1 day)",
                Long.class));
        assumeTrue(secondsToNextDay > 60, "한국 자정 직전이라 건너뜀");
        LocalDateTime dbNow = jdbc.queryForObject("select utc_timestamp()", LocalDateTime.class);
        now = dbNow.toInstant(ZoneOffset.UTC);
        clock.set(now);
        today = LocalDate.ofInstant(now, ZoneId.of("Asia/Seoul"));

        data = new TestData(jdbc);
        academyId = data.academy("미리보기 숨김 학원");
        data.enforceLicenses(academyId);
        // 단어시험 교사 결과를 열려면 학원 기능이 켜져 있어야 한다
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true}}",
                academyId);
        data.license(academyId, "L2-B1", today.minusDays(10), today.plusDays(20), 30);
        classId = data.clazz(academyId, "L2-B1", "그린 A반", TestData.uniqueAccessCode(), "active");
        otherClassId = data.clazz(academyId, "L2-B1", "그린 B반", TestData.uniqueAccessCode(), "active");
        teacherId = data.staff(academyId, "김교사", "teacher");
        adminId = data.staff(academyId, "관리자", "admin");
        operatorId = data.operator("운영자");
        data.assignTeacher(classId, teacherId);
        ga = data.student(academyId, "가학생");
        na = data.student(academyId, "나학생");
        data.enroll(classId, ga);
        data.enroll(classId, na);
        data.session(classId, 5, CODE, today, "scheduled");
        tracks = data.lessonContent(CODE, 1, 2, List.of("us_w"));
        data.words(CODE, 3);

        previewId = previews.ensure(academyId, teacherId, classId);
        int duration = Objects.requireNonNull(jdbc.queryForObject(
                "select duration_ms from track where id = ?", Integer.class, tracks.get("p1:us_w")));
        flush(previewId, UserRole.PREVIEW_STUDENT, 0, duration);
        flush(ga, UserRole.STUDENT, 0, 1000);
        assertThat(send(
                        mvc.put()
                                .uri("/api/v1/student/lessons/" + CODE + "/word-study")
                                .cookie(cookies.access(previewId, UserRole.PREVIEW_STUDENT, academyId)),
                        "{\"memKnown\":1}"))
                .hasStatusOk();
        for (int no = 1; no <= 4; no++) {
            jdbc.update(
                    "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, 'B', ?, ?, ?)",
                    data.lessonId(CODE),
                    no,
                    "뜻" + no,
                    "word" + no);
        }
        jdbc.update(
                "insert into word_test_submission (grading_mode, client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, score, total, created_at) values ('ai', ?, ?, ?, 'B', 1, 'homework/k.jpg',"
                        + " 'graded', 3, 4, ?)",
                UUID.randomUUID().toString(),
                previewId,
                data.lessonId(CODE),
                dbNow);
        // 기록이 실제로 있는 상태인지 먼저 확인(기록 없는 미리보기 학생으로는 제외를 증명하지 못한다)
        assertThat(count(
                        "select count(*) from lesson_progress where student_id = ? and completed_at is not null",
                        previewId))
                .as("미리보기 학생이 오늘 회차 완료")
                .isEqualTo(1);
        assertThat(count("select count(*) from word_study where student_id = ?", previewId))
                .isEqualTo(1);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private void flush(long student, UserRole role, int start, int end) {
        String json = "{\"clientSessionId\":\"" + UUID.randomUUID() + "\",\"trackId\":" + tracks.get("p1:us_w")
                + ",\"startedAt\":\"" + now.minusSeconds(60) + "\",\"userAgent\":\"test\",\"segments\":[{\"startMs\":"
                + start + ",\"endMs\":" + end + ",\"recordedAt\":\"" + now.minusSeconds(1) + "\"}],\"final\":false}";
        assertThat(send(
                        mvc.post().uri("/api/v1/listening/flush").cookie(cookies.access(student, role, academyId)),
                        json))
                .hasStatusOk();
    }

    private MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request, String json) {
        return request.cookie(AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private Cookie teacher() {
        return cookies.access(teacherId, UserRole.TEACHER, academyId);
    }

    private Cookie admin() {
        return cookies.access(adminId, UserRole.ADMIN, academyId);
    }

    private MvcTestResult get(String uri, Cookie access) {
        return mvc.get().uri(uri).cookie(access).exchange();
    }

    @Test
    void 교사_반_목록_매트릭스_회차_상세에_없다() {
        assertThat(get("/api/v1/teacher/classes", teacher()))
                .bodyJson()
                .extractingPath("$.items[0].studentCount")
                .isEqualTo(2);
        assertThat(get("/api/v1/teacher/classes/" + classId + "/matrix", teacher()))
                .bodyJson()
                .extractingPath("$.students[*].id")
                .asArray()
                .containsExactly((int) ga, (int) na);
        assertThat(get("/api/v1/teacher/classes/" + classId + "/lessons/" + CODE, teacher()))
                .bodyJson()
                .extractingPath("$.rows[*].student.id")
                .asArray()
                .containsExactly((int) ga, (int) na);
        assertThat(get("/api/v1/teacher/classes/" + classId + "/students/" + previewId, teacher()))
                .hasStatus(404);
    }

    @Test
    void 교사_단어시험_결과에_없다() {
        assertThat(get(
                        "/api/v1/teacher/classes/" + classId + "/word-tests?lessonCode=" + CODE + "&section=B",
                        teacher()))
                .bodyJson()
                .extractingPath("$.students[*].studentId")
                .asArray()
                .containsExactly((int) ga, (int) na);
    }

    @Test
    void 관리자_반_학생_수_명단_검색에_없다() {
        assertThat(get("/api/v1/admin/classes/" + classId, admin()))
                .bodyJson()
                .extractingPath("$.studentCount")
                .isEqualTo(2);
        assertThat(get("/api/v1/admin/classes/" + classId + "/students", admin()))
                .bodyJson()
                .extractingPath("$.total")
                .isEqualTo(2);
        assertThat(send(mvc.post().uri("/api/v1/admin/students/search").cookie(admin()), "{\"name\":\"미리보기\"}"))
                .bodyJson()
                .extractingPath("$.items")
                .asArray()
                .isEmpty();
    }

    @Test
    void 관리자_학생_수정_재발급_이동은_미리보기_학생에게_404() {
        assertThat(send(mvc.patch().uri("/api/v1/admin/students/" + previewId).cookie(admin()), "{\"name\":\"바꿈\"}"))
                .hasStatus(404);
        assertThat(send(
                        mvc.post()
                                .uri("/api/v1/admin/classes/" + classId + "/students/personal-codes/regenerate")
                                .cookie(admin()),
                        "{\"studentIds\":[" + previewId + "]}"))
                .hasStatus(404);
        assertThat(send(
                        mvc.post()
                                .uri("/api/v1/admin/students/" + previewId + "/move")
                                .cookie(admin()),
                        "{\"toClassId\":" + otherClassId + "}"))
                .hasStatus(404);
    }

    @Test
    void 명단_가져오기_같은_이름_경고에_없다() {
        assertThat(send(
                        mvc.post().uri("/api/v1/admin/roster-imports/check").cookie(admin()),
                        "{\"classes\":[{\"existingClassId\":" + otherClassId
                                + ",\"students\":[{\"name\":\"미리보기 학생\"}]}]}"))
                .bodyJson()
                .extractingPath("$.warnings")
                .asArray()
                .isEmpty();
    }

    @Test
    void 사용권_사용_좌석에_없다() {
        assertThat(get("/api/v1/admin/licenses", admin()))
                .bodyJson()
                .extractingPath("$.items[0].usedSeats")
                .isEqualTo(2);
    }

    @Test
    void 관리자_대시보드에_없다() {
        MvcTestResult result = get("/api/v1/admin/dashboard", admin());

        assertThat(result).bodyJson().extractingPath("$.activeStudentsToday").isEqualTo(1);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[?(@.id == " + classId + ")].completedRate")
                .asArray()
                .containsExactly(0.0);
    }

    @Test
    void 사용량_뷰와_일별_계산에_없다() {
        Map<String, Object> view = jdbc.queryForMap(
                "select enrolled_students, listened_students, completed_lessons from usage_today where academy_id = ?",
                academyId);
        assertThat(((Number) view.get("listened_students")).intValue())
                .as("일반 학생 기록이 세어지는지 먼저")
                .isEqualTo(1);
        assertThat(((Number) view.get("enrolled_students")).intValue()).isEqualTo(2);
        assertThat(((Number) view.get("completed_lessons")).intValue()).isZero();

        UsageCounts daily = counter.count(academyId, today, true);
        assertThat(daily.enrolledStudents()).isEqualTo(2);
        assertThat(daily.listenedStudents()).isEqualTo(1);
        assertThat(daily.completedLessons()).isZero();
    }

    @Test
    void 운영자_프리토킹_학생_목록에_없다() {
        assertThat(get("/api/v1/system/academies/" + academyId + "/talk/students", cookies.operatorAccess(operatorId)))
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactlyInAnyOrder((int) ga, (int) na);
    }

    @Test
    void 운영자가_미리보기_학생의_프리토킹을_켜면_404() {
        assertThat(send(
                        mvc.put()
                                .uri("/api/v1/system/academies/" + academyId + "/talk/students")
                                .cookie(cookies.operatorAccess(operatorId)),
                        "{\"studentIds\":[" + previewId + "],\"enabled\":true}"))
                .hasStatus(404);
        assertThat(count("select count(*) from talk_student_access where student_id = ?", previewId))
                .isZero();
    }
}
