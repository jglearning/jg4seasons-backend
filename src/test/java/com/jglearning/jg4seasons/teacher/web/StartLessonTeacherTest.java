package com.jglearning.jg4seasons.teacher.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.atIndex;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.NewClass;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
 * 시작 회차가 있는 반(ADR 0058)의 교사 화면. 반은 운영과 같은 경로(ClassManagement.create)로 만든다 — 시작 회차 7, 개강일 = 오늘(화), 화·목, 진도표 18행. 매트릭스·진도표·휴강
 * 편집은 받은 행으로 계산하고, 앞 회차 상세는 404.
 */
@IntegrationTest
@Transactional
class StartLessonTeacherTest {

    static final Instant NOON = Instant.parse("2026-11-10T03:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    ClassManagement classes;

    @Autowired
    BookDirectory books;

    TestData data;
    long academyId;
    long teacherId;
    long classId;
    long studentId;

    @BeforeEach
    void setUp() {
        clock.set(NOON);
        data = new TestData(jdbc);
        academyId = data.academy("시작 회차 학원");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = classes.create(
                        academyId,
                        new NewClass(
                                "가반",
                                books.findLessons("L2-B1").orElseThrow(),
                                7,
                                TODAY,
                                List.of(2, 4),
                                Set.of(teacherId)),
                        data.adminActor(academyId))
                .id();
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private MvcTestResult get(String path) {
        return mvc.get()
                .uri("/api/v1/teacher/classes/" + classId + path)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();
    }

    /** 같은 학원·교사의 다른 반(운영 경로). 개강일은 오늘 */
    private long newClass(String name, String bookCode, int startLessonNumber) {
        return classes.create(
                        academyId,
                        new NewClass(
                                name,
                                books.findLessons(bookCode).orElseThrow(),
                                startLessonNumber,
                                TODAY,
                                List.of(2, 4),
                                Set.of(teacherId)),
                        data.adminActor(academyId))
                .id();
    }

    private MvcTestResult getOf(long ofClass, String path) {
        return mvc.get()
                .uri("/api/v1/teacher/classes/" + ofClass + path)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();
    }

    private MvcTestResult cancelAndShift(long ofClass, int seq) {
        return mvc.post()
                .uri("/api/v1/teacher/classes/" + ofClass + "/sessions/" + seq + "/cancel")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftFollowing\":true}")
                .exchange();
    }

    /** n을 count번 */
    private static List<Integer> times(int n, int count) {
        return java.util.Collections.nCopies(count, n);
    }

    private static List<Integer> concat(List<Integer> first, List<Integer> second, List<Integer> third) {
        return java.util.stream.Stream.of(first, second, third)
                .flatMap(List::stream)
                .toList();
    }

    // 교재 묶음(#177): 회차에 붙은 값이라 seq·시작 회차와 무관

    @Test
    void 시작_회차_17_반의_매트릭스는_모든_열이_묶음_3() {
        long from17 = newClass("다반", "L2-B1", 17);

        MvcTestResult result = getOf(from17, "/matrix?fromSeq=1&toSeq=8");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.number"))
                .containsExactly(17, 18, 19, 20, 21, 22, 23, 24);
        // seq로 세면 1이 나온다 — 묶음은 회차의 값
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.module"))
                .isEqualTo(times(3, 8));
        assertThat(this.<List<String>>read(result, "$.sessions[*].lesson.groupLabel"))
                .hasSize(8)
                .containsOnly("겨울 3");
    }

    @Test
    void 매트릭스_회차마다_교재_묶음_번호와_이름() {
        long from1 = newClass("라반", "L2-B1", 1);

        MvcTestResult result = getOf(from1, "/matrix?fromSeq=1&toSeq=24");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.module"))
                .isEqualTo(concat(times(1, 8), times(2, 8), times(3, 8)));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sessions[7].lesson.groupLabel")
                .isEqualTo("겨울 1");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sessions[8].lesson.groupLabel")
                .isEqualTo("겨울 2");
    }

    @Test
    void 보충_회차가_있는_권의_묶음() {
        long black = newClass("마반", "K-B1", 1);

        MvcTestResult result = getOf(black, "/matrix?fromSeq=1&toSeq=28");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.sessions[*].lesson.code"))
                .hasSize(28)
                .contains("K-B1-S1", atIndex(6))
                .contains("K-B1-07", atIndex(7))
                .contains("K-B1-S4", atIndex(27));
        List<Integer> modules = read(result, "$.sessions[*].lesson.module");
        // 보충 1(7번째)·Day 7(8번째)은 묶음 1, 9번째부터 2, 보충 4(28번째)는 4
        assertThat(modules).startsWith(1, 1, 1, 1, 1, 1, 1, 1, 2).endsWith(4, 4, 4, 4);
        assertThat(modules.subList(8, 16)).containsOnly(2);
        assertThat(modules.subList(16, 24)).containsOnly(3);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.sessions[27].lesson.groupLabel")
                .isEqualTo("새봄 4");
    }

    @Test
    void 한_범위에_묶음_둘이_섞이면_열마다_제_묶음() {
        long from1 = newClass("바반", "L2-B1", 1);
        // seq 8(8회차)을 휴강하고 밀면 8회차가 seq 9로, 9회차부터 한 칸씩 뒤로
        assertThat(cancelAndShift(from1, 8)).hasStatusOk();

        MvcTestResult result = getOf(from1, "/matrix?fromSeq=9&toSeq=16");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.number"))
                .containsExactly(8, 9, 10, 11, 12, 13, 14, 15);
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.module"))
                .containsExactly(1, 2, 2, 2, 2, 2, 2, 2);
        assertThat(this.<List<String>>read(result, "$.sessions[*].lesson.groupLabel"))
                .containsExactly("겨울 1", "겨울 2", "겨울 2", "겨울 2", "겨울 2", "겨울 2", "겨울 2", "겨울 2");
    }

    @Test
    void 시작_회차_17_반의_진도표는_모든_행이_묶음_3() {
        long from17 = newClass("사반", "L2-B1", 17);

        MvcTestResult result = getOf(from17, "/sessions");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.items[*].lesson.module")).isEqualTo(times(3, 8));
        assertThat(this.<List<String>>read(result, "$.items[*].lesson.groupLabel"))
                .hasSize(8)
                .containsOnly("겨울 3");
    }

    @Test
    void 진도표_회차마다_교재_묶음_번호와_이름() {
        long from1 = newClass("아반", "L2-B1", 1);

        MvcTestResult result = getOf(from1, "/sessions");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<Integer>>read(result, "$.items[*].lesson.module"))
                .isEqualTo(concat(times(1, 8), times(2, 8), times(3, 8)));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[16].lesson.groupLabel")
                .isEqualTo("겨울 3");
    }

    @Test
    void 휴강_후_밀기로_생긴_행도_회차의_묶음() {
        long from1 = newClass("자반", "L2-B1", 1);

        MvcTestResult result = cancelAndShift(from1, 8);

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].lesson.code");
        assertThat(codes)
                .hasSize(25)
                .contains("L2-B1-08", atIndex(7))
                .contains("L2-B1-08", atIndex(8))
                .contains("L2-B1-09", atIndex(9));
        List<Integer> modules = read(result, "$.items[*].lesson.module");
        // seq 8(휴강 행)·seq 9(같은 회차 새 행)는 묶음 1, seq 10(9회차)부터 2 — seq로 세면 seq 9가 2가 된다
        assertThat(modules.subList(0, 9)).containsOnly(1);
        assertThat(modules.subList(9, 17)).containsOnly(2);
        assertThat(modules.subList(17, 25)).containsOnly(3);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[8].lesson.groupLabel")
                .isEqualTo("겨울 1");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[9].lesson.groupLabel")
                .isEqualTo("겨울 2");
    }

    @Test
    void 날짜_변경_응답에도_회차의_묶음() {
        long from17 = newClass("차반", "L2-B1", 17);

        MvcTestResult result = mvc.patch()
                .uri("/api/v1/teacher/classes/" + from17 + "/sessions/2")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"scheduledDate\":\"2026-11-11\",\"shiftFollowing\":true}")
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items[1].scheduledDate").isEqualTo("2026-11-11");
        assertThat(this.<List<Integer>>read(result, "$.items[*].lesson.module")).isEqualTo(times(3, 8));
        assertThat(this.<List<String>>read(result, "$.items[*].lesson.groupLabel"))
                .hasSize(8)
                .containsOnly("겨울 3");
    }

    @Test
    void 보충_회차가_있는_권의_진도표() {
        long black = newClass("카반", "K-B1", 1);

        MvcTestResult result = getOf(black, "/sessions");

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.items[*].lesson.code"))
                .hasSize(28)
                .contains("K-B1-S1", atIndex(6))
                .contains("K-B1-07", atIndex(7))
                .contains("K-B1-S4", atIndex(27));
        List<Integer> modules = read(result, "$.items[*].lesson.module");
        // 묶음은 회차 코드 끝 숫자가 아니라 진도표 순서 번호 기준: 보충 1(7번째)·Day 7(8번째)은 1, 9번째(Day 8)부터 2
        assertThat(modules).startsWith(1, 1, 1, 1, 1, 1, 1, 1, 2).endsWith(4, 4, 4, 4);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[27].lesson.groupLabel")
                .isEqualTo("새봄 4");
    }

    @Test
    void 묶음_이름은_그_반_권의_시즌() {
        long spring = newClass("타반", "L2-B2", 1);

        MvcTestResult sessions = getOf(spring, "/sessions");
        MvcTestResult matrix = getOf(spring, "/matrix?fromSeq=1&toSeq=8");

        assertThat(sessions)
                .bodyJson()
                .extractingPath("$.items[0].lesson.groupLabel")
                .isEqualTo("봄 1");
        assertThat(matrix)
                .bodyJson()
                .extractingPath("$.sessions[0].lesson.groupLabel")
                .isEqualTo("봄 1");
    }

    @Test
    void 반_목록의_오늘_회차도_회차의_묶음() {
        long from17 = newClass("파반", "L2-B1", 17);

        MvcTestResult result = mvc.get()
                .uri("/api/v1/teacher/classes")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();

        assertThat(result).hasStatusOk();
        String current = "$.items[?(@.id == " + from17 + ")].current";
        // 오늘이 seq 1·17회차 — seq로 세면 1이 나온다
        assertThat(this.<List<Integer>>read(result, current + ".seq")).containsExactly(1);
        assertThat(this.<List<String>>read(result, current + ".lesson.code")).containsExactly("L2-B1-17");
        assertThat(this.<List<Integer>>read(result, current + ".lesson.module")).containsExactly(3);
        assertThat(this.<List<String>>read(result, current + ".lesson.groupLabel"))
                .containsExactly("겨울 3");
    }

    private static <T> T read(MvcTestResult result, String path) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), path);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 매트릭스_기본_범위는_진도표_앞_8열이고_시작_회차부터() {
        MvcTestResult result = get("/matrix");

        assertThat(result).hasStatusOk();
        // 범위를 주지 않으면 오늘 seq가 든 8개 묶음(seq 1~8 = 회차 7~14)
        assertThat(this.<List<Integer>>read(result, "$.sessions[*].lesson.number"))
                .containsExactly(7, 8, 9, 10, 11, 12, 13, 14);
        // 앞 회차가 없으니 밀린 칸도 없다
        assertThat(this.<List<Boolean>>read(result, "$..overdue")).isNotEmpty().containsOnly(false);
    }

    @Test
    void 개강_뒤_밀린_칸은_시작_회차부터만() {
        // 개강일이 일주일 전(화): 11/3 = 7회차, 11/5 = 8회차, 오늘 11/10 = 9회차
        long lateClass = classes.create(
                        academyId,
                        new NewClass(
                                "나반",
                                books.findLessons("L2-B1").orElseThrow(),
                                7,
                                TODAY.minusDays(7),
                                List.of(2, 4),
                                Set.of(teacherId)),
                        data.adminActor(academyId))
                .id();
        long late = data.student(academyId, "나학생");
        data.enroll(lateClass, late);

        MvcTestResult result = mvc.get()
                .uri("/api/v1/teacher/classes/" + lateClass + "/matrix")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId))
                .exchange();

        assertThat(result).hasStatusOk();
        String cells = "$.cells['" + late + "']";
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-07'].overdue")
                .isEqualTo(true);
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-08'].overdue")
                .isEqualTo(true);
        assertThat(result)
                .bodyJson()
                .extractingPath(cells + "['L2-B1-09'].overdue")
                .isEqualTo(false);
        assertThat(this.<List<Boolean>>read(result, "$..overdue"))
                .filteredOn(o -> o)
                .hasSize(2);
    }

    @Test
    void 학생_상세는_진도표_회차만() {
        MvcTestResult result = get("/students/" + studentId);

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.lessons[*].code");
        assertThat(codes).startsWith("L2-B1-07").doesNotContain("L2-B1-01", "L2-B1-06");
    }

    @Test
    void 관리자_현황은_시작_회차가_지금_회차() {
        long adminId = data.staff(academyId, "가관리자", "admin");

        MvcTestResult result = mvc.get()
                .uri("/api/v1/admin/dashboard")
                .cookie(cookies.access(adminId, UserRole.ADMIN, academyId))
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.classes[0].current.seq").isEqualTo(1);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[0].current.lesson.code")
                .isEqualTo("L2-B1-07");
    }

    @Test
    void 매트릭스_전체_범위는_18열() {
        MvcTestResult result = get("/matrix?fromSeq=1&toSeq=18");

        assertThat(result).hasStatusOk();
        List<Integer> numbers = read(result, "$.sessions[*].lesson.number");
        assertThat(numbers).hasSize(18).startsWith(7).endsWith(24);
    }

    @Test
    void 진도표는_18행이고_첫_행이_시작_회차() {
        MvcTestResult result = get("/sessions");

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].lesson.code");
        assertThat(codes).hasSize(18).startsWith("L2-B1-07").endsWith("L2-B1-24");
        assertThat(result).bodyJson().extractingPath("$.items[0].seq").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.items[0].scheduledDate").isEqualTo("2026-11-10");
    }

    @Test
    void 첫_행을_휴강하고_밀면_19행이고_시작_회차가_다음_수업일로() {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/teacher/classes/" + classId + "/sessions/1/cancel")
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shiftFollowing\":true}")
                .exchange();

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].lesson.code");
        assertThat(codes)
                .hasSize(19)
                .startsWith("L2-B1-07", "L2-B1-07", "L2-B1-08")
                .endsWith("L2-B1-24");
        assertThat(result).bodyJson().extractingPath("$.items[0].status").isEqualTo("cancelled");
        assertThat(result).bodyJson().extractingPath("$.items[1].scheduledDate").isEqualTo("2026-11-12");
    }

    @Test
    void 앞_회차_상세는_404이고_시작_회차는_200() {
        data.lessonContent("L2-B1-01", 1, 1, List.of("us_w"));
        data.lessonContent("L2-B1-07", 1, 1, List.of("us_w"));

        MvcTestResult front = get("/lessons/L2-B1-01");

        assertThat(front).hasStatus(404);
        assertThat(front).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(get("/lessons/L2-B1-07")).hasStatusOk();
    }
}
