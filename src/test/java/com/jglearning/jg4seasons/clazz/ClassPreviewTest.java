package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;
import com.jglearning.jg4seasons.clazz.api.StudentClass;
import com.jglearning.jg4seasons.clazz.api.StudentClasses;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 반 미리보기 소속(ADR 0047, #112): 미리보기 학생의 반은 enrollment가 아닌 class_preview, 회차는 전부 열림. 오늘 = 서울 2026-11-10, 진도표 5회차 11/10 ·
 * 6회차 11/11.
 */
@IntegrationTest
@Transactional
class ClassPreviewTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 10);
    /** 서울 2026-11-10 12:00 */
    static final Instant NOON_NOV_10 = Instant.parse("2026-11-10T03:00:00Z");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    ClassPreviews previews;

    @Autowired
    StudentClasses studentClasses;

    TestData data;
    long academyId;
    long classId;
    long teacherId;
    long studentId;
    long previewId;

    @BeforeEach
    void setUp() {
        clock.set(NOON_NOV_10);
        data = new TestData(jdbc);
        academyId = data.academy("미리보기 학원");
        classId = data.clazz(academyId, "L2-B1", "그린 A반", TestData.uniqueAccessCode(), "active");
        teacherId = data.staff(academyId, "박교사", "teacher");
        data.assignTeacher(classId, teacherId);
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        previewId = data.previewStudent(academyId);
        data.session(classId, 5, "L2-B1-05", TODAY, "scheduled");
        data.session(classId, 6, "L2-B1-06", TODAY.plusDays(1), "scheduled");
        data.lessonContent("L2-B1-05", 1, 1, List.of("us_w"));
        data.lessonContent("L2-B1-06", 1, 1, List.of("us_w"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private void attach() {
        previews.lockClass(academyId, classId);
        previews.attach(academyId, classId, teacherId, previewId);
    }

    private Cookie previewAccess() {
        return cookies.access(previewId, UserRole.PREVIEW_STUDENT, academyId);
    }

    private MvcTestResult get(String uri, Cookie access) {
        return mvc.get().uri(uri).cookie(access).exchange();
    }

    @Test
    void 미리보기_학생은_반_소속으로_보이고_회차가_전부_열린_반이다() {
        attach();

        List<StudentClass> classes = studentClasses.currentClasses(academyId, previewId);

        assertThat(classes).extracting(StudentClass::classId).containsExactly(classId);
        assertThat(classes.getFirst().allowFutureLessons()).isTrue();
    }

    @Test
    void 미리보기_학생은_학생_홈을_연다() {
        attach();

        assertThat(get("/api/v1/student/home", previewAccess())).hasStatusOk();
    }

    @Test
    void 미리보기_학생은_미래_회차가_열리고_같은_반_학생은_잠긴다() {
        attach();

        assertThat(get("/api/v1/student/lessons/L2-B1-06", previewAccess())).hasStatusOk();
        MvcTestResult student = get("/api/v1/student/lessons/L2-B1-06", cookies.studentAccess(studentId, academyId));
        assertThat(student).hasStatus(423);
        assertThat(student).bodyJson().extractingPath("$.code").isEqualTo("LESSON_LOCKED");
    }

    @Test
    void 미리보기_소속은_enrollment에_없다() {
        attach();

        assertThat(jdbc.queryForObject("select count(*) from enrollment where student_id = ?", Long.class, previewId))
                .isZero();
    }

    @Test
    void 다른_학원_반을_잠그면_404() {
        long otherAcademy = data.academy("다른 학원");

        assertThatThrownBy(() -> previews.lockClass(otherAcademy, classId))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }

    @Test
    void 잠금_읽기로_찾고_replace는_옛_학생을_돌려준다() {
        attach();
        long next = data.previewStudent(academyId);

        previews.lockClass(academyId, classId);
        assertThat(previews.studentOf(academyId, classId, teacherId)).contains(previewId);
        assertThat(previews.replace(academyId, classId, teacherId, next)).isEqualTo(previewId);

        assertThat(previews.studentOf(academyId, classId, teacherId)).contains(next);
        assertThat(studentClasses.currentClasses(academyId, previewId)).isEmpty();
        assertThat(studentClasses.currentClasses(academyId, next))
                .extracting(StudentClass::classId)
                .containsExactly(classId);
    }
}
