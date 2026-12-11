package com.jglearning.jg4seasons.wordtest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 단어시험 회차 목록(ADR 0052): 학생 반의 열린 회차 중 문항이 있는 회차, 진도표 순서. 오늘 = 서울 2026-11-26. 반 진도표(seq 순): 05(11/20) · 04(11/24, 문항
 * 없음) · 03(11/25, 휴강만) · 01(11/26) · 02(11/27, 미래)
 */
@IntegrationTest
@Transactional
class WordTestLessonsTest {

    static final String URL = "/api/v1/word-tests/lessons";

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
    long classId;
    long studentId;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-11-26T03:00:00Z"));
        data = new TestData(jdbc);
        academyId = data.academy("회차 목록 학원");
        WordTestUploadTest.enableSelfMarking(jdbc, academyId);
        classId = data.clazz(academyId, "L2-B1", "목록 반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 1, "L2-B1-05", LocalDate.of(2026, 11, 20), "scheduled");
        data.session(classId, 2, "L2-B1-04", LocalDate.of(2026, 11, 24), "scheduled");
        data.session(classId, 3, "L2-B1-03", LocalDate.of(2026, 11, 25), "cancelled");
        data.session(classId, 4, "L2-B1-01", LocalDate.of(2026, 11, 26), "scheduled");
        data.session(classId, 5, "L2-B1-02", LocalDate.of(2026, 11, 27), "scheduled");
        for (String code : List.of("L2-B1-05", "L2-B1-03", "L2-B1-01", "L2-B1-02")) {
            item(code, "B");
        }
    }

    @AfterEach
    void tearDown() {
        clock.reset();
    }

    @Test
    void 열린_회차_중_문항_있는_것만_진도표_순서로() {
        MvcTestResult result = lessons();

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01"));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.items[*].title")
                .asArray()
                .allSatisfy(title -> assertThat((String) title).isNotBlank());
    }

    @Test
    void 영역_하나에만_문항이_있어도_들어간다() {
        item("L2-B1-04", "D");

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-04", "L2-B1-01"));
    }

    @Test
    void 학원_날짜가_UTC보다_하루_앞서면_학원_날짜로_연다() {
        // 서울 11/27 00:30 = UTC 11/26 15:30. UTC 날짜로 열면 11/27 회차가 빠진다
        clock.set(Instant.parse("2026-11-26T15:30:00Z"));
        data.session(classId, 6, "L2-B1-06", LocalDate.of(2026, 11, 28), "scheduled");
        item("L2-B1-06", "B");

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01", "L2-B1-02"));
    }

    @Test
    void 학원_타임존이_다르면_그_학원_날짜로() {
        // UTC 11/26 03:00 = LA 11/25 19:00 — 서울로 고정하면 11/26 회차가 들어온다
        jdbc.update(
                "update academy set settings = json_set(settings, '$.timezone', 'America/Los_Angeles') where id = ?",
                academyId);

        assertThat(lessons()).bodyJson().extractingPath("$.items[*].lessonCode").isEqualTo(List.of("L2-B1-05"));
    }

    @Test
    void 반이_여럿이면_반_id_순으로_반마다_진도표_순서() {
        // 뒤 반(id가 큼)의 수업일이 더 이르고, 진도표 순서는 회차 번호와 반대 — 날짜·번호 순이면 실패
        long second = data.clazz(academyId, "L2-B2", "둘째 권 반", TestData.uniqueAccessCode(), "active");
        data.enroll(second, studentId);
        data.session(second, 1, "L2-B2-02", LocalDate.of(2026, 11, 10), "scheduled");
        data.session(second, 2, "L2-B2-01", LocalDate.of(2026, 11, 12), "scheduled");
        item("L2-B2-01", "B");
        item("L2-B2-02", "B");

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01", "L2-B2-02", "L2-B2-01"));
    }

    @Test
    void 두_반이_같은_권이면_회차는_한_번만() {
        long second = data.clazz(academyId, "L2-B1", "둘째 반", TestData.uniqueAccessCode(), "active");
        data.enroll(second, studentId);
        data.session(second, 1, "L2-B1-01", LocalDate.of(2026, 11, 21), "scheduled");

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01"));
    }

    @Test
    void 사용권이_끝난_권의_반은_빼고_다른_학원_반은_섞이지_않는다() {
        data.enforceLicenses(academyId);
        data.license(academyId, "L2-B1", LocalDate.of(2026, 3, 1), LocalDate.of(2027, 2, 28), 100);
        data.license(academyId, "L2-B2", LocalDate.of(2025, 3, 1), LocalDate.of(2025, 12, 31), 100);
        long expired = data.clazz(academyId, "L2-B2", "끝난 권 반", TestData.uniqueAccessCode(), "active");
        data.enroll(expired, studentId);
        data.session(expired, 1, "L2-B2-01", LocalDate.of(2026, 11, 20), "scheduled");
        item("L2-B2-01", "B");
        long otherAcademy = data.academy("다른 학원");
        long otherClass = data.clazz(otherAcademy, "L2-B1", "다른 학원 반", TestData.uniqueAccessCode(), "active");
        data.session(otherClass, 1, "L2-B1-06", LocalDate.of(2026, 11, 20), "scheduled");
        // 소속까지 어긋나게 넣어(enrollment에는 학원 칸이 없다) 학원 조건이 막는지 본다(#127 리뷰 4)
        data.enroll(otherClass, studentId);
        item("L2-B1-06", "B");

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01"));
    }

    @Test
    void 해당_회차가_없으면_빈_목록() {
        jdbc.update("delete from word_test_item where lesson_id in (select id from lesson where code like 'L2-B1-%')");

        MvcTestResult result = lessons();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @Test
    void 기능이_꺼졌거나_허용_반_밖이면_404() {
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},\"wordTest\":{\"classIds\":[-1]}}",
                academyId);
        assertDisabled(lessons());

        jdbc.update("update academy set settings = '{\"timezone\":\"Asia/Seoul\"}' where id = ?", academyId);
        assertDisabled(lessons());
    }

    @Test
    void 허용_설정이_없으면_반이_없는_학생은_빈_목록() {
        // 학원 전체 허용에서는 반이 없어도 404가 아니다 — 거부는 허용 반 목록이 있을 때만(#133)
        data.leave(classId, studentId);

        MvcTestResult result = lessons();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @Test
    void 두_반_중_허용된_반의_회차만() {
        long second = data.clazz(academyId, "L2-B2", "허용 안 된 반", TestData.uniqueAccessCode(), "active");
        data.enroll(second, studentId);
        data.session(second, 1, "L2-B2-01", LocalDate.of(2026, 11, 20), "scheduled");
        item("L2-B2-01", "B");
        jdbc.update(
                "update academy set settings = ? where id = ?",
                "{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true},\"wordTest\":{\"classIds\":[" + classId
                        + "]}}",
                academyId);

        assertThat(lessons())
                .bodyJson()
                .extractingPath("$.items[*].lessonCode")
                .isEqualTo(List.of("L2-B1-05", "L2-B1-01"));
    }

    private static void assertDisabled(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("FEATURE_DISABLED");
    }

    private void item(String code, String section) {
        jdbc.update(
                "insert into word_test_item (lesson_id, section, no, prompt, answer) values (?, ?, 1, '뜻', 'word')",
                data.lessonId(code),
                section);
    }

    private MvcTestResult lessons() {
        return mvc.get()
                .uri(URL)
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }
}
