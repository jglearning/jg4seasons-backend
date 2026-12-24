package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.clazz.api.ClassChange;
import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.ClassSchedules;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.clazz.api.NewClass;
import com.jglearning.jg4seasons.clazz.api.ScheduleEntry;
import com.jglearning.jg4seasons.clazz.api.SessionStatus;
import com.jglearning.jg4seasons.clazz.persistence.AccessCodeLookup;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore.SessionRow;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import jakarta.persistence.EntityManager;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 반 생성(진도표 24행 + 가입 코드)·조회·변경·가입 코드 재발급. 다른 학원 반은 404. */
@IntegrationTest
@Transactional
class ClassManagementTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 9);

    @Autowired
    ClassManagement classes;

    @Autowired
    ClassSchedules schedules;

    @Autowired
    BookDirectory books;

    @Autowired
    ClassSessionStore sessions;

    @Autowired
    AccessCodeLookup accessCodes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    EntityManager entityManager;

    TestData data;
    long academyId;
    long otherAcademy;
    AuditActor actor;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("반 관리 학원");
        otherAcademy = data.academy("다른 학원");
        actor = data.adminActor(academyId);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private NewClass newClass(String name, List<Integer> weekdays) {
        var lessons = books.findLessons("L2-B1").orElseThrow();
        return new NewClass(name, lessons, 1, MONDAY, weekdays, Set.of());
    }

    private NewClass newClassFrom(String bookCode, int startLessonNumber, List<Integer> weekdays) {
        var lessons = books.findLessons(bookCode).orElseThrow();
        return new NewClass("가반", lessons, startLessonNumber, MONDAY, weekdays, Set.of());
    }

    private int count(String table) {
        entityManager.flush();
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    @Test
    void 새_반은_그_학원_맨_뒤() {
        data.sortOrder(data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active"), 5);
        data.sortOrder(data.clazz(academyId, "L2-B1", "나반", TestData.uniqueAccessCode(), "archived"), 9);
        data.sortOrder(data.clazz(otherAcademy, "L2-B1", "다반", TestData.uniqueAccessCode(), "active"), 40);

        ClassDetail created = classes.create(academyId, newClass("라반", List.of(1, 3)), actor);

        entityManager.flush();
        assertThat(data.sortOrderOf(created.id())).isEqualTo(10);
    }

    @Test
    void 목록은_정한_순서이고_상태로_걸러도_같다() {
        long ga = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        long na = data.clazz(academyId, "L2-B1", "나반", TestData.uniqueAccessCode(), "finished");
        long da = data.clazz(academyId, "L2-B1", "다반", TestData.uniqueAccessCode(), "active");
        data.sortOrder(ga, 3);
        data.sortOrder(na, 1);
        data.sortOrder(da, 2);

        assertThat(classes.list(academyId, Optional.empty()))
                .extracting(ClassDetail::id)
                .containsExactly(na, da, ga);
        assertThat(classes.list(academyId, Optional.of(ClassStatus.ACTIVE)))
                .extracting(ClassDetail::id)
                .containsExactly(da, ga);
    }

    @Test
    void 순서_값이_같으면_id_순() {
        long ga = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        long na = data.clazz(academyId, "L2-B1", "나반", TestData.uniqueAccessCode(), "active");
        long da = data.clazz(academyId, "L2-B1", "다반", TestData.uniqueAccessCode(), "active");
        data.sortOrder(da, 0);
        data.sortOrder(ga, 4);
        data.sortOrder(na, 4);

        assertThat(classes.list(academyId, Optional.empty()))
                .extracting(ClassDetail::id)
                .containsExactly(da, ga, na);
    }

    /** 가·나·다·라 반(순서 값 10·20·30·40)의 id */
    private long[] fourOrdered(long academy) {
        long[] ids = new long[4];
        String[] names = {"가반", "나반", "다반", "라반"};
        for (int i = 0; i < 4; i++) {
            ids[i] = data.clazz(academy, "L2-B1", names[i], TestData.uniqueAccessCode(), "active");
            data.sortOrder(ids[i], (i + 1) * 10);
        }
        return ids;
    }

    private List<Integer> sortOrders(long... ids) {
        entityManager.flush();
        entityManager.clear();
        return java.util.Arrays.stream(ids).mapToObj(data::sortOrderOf).toList();
    }

    @Test
    void 보낸_순서대로_1부터_매긴다() {
        long[] c = fourOrdered(academyId);

        classes.reorder(academyId, List.of(c[2], c[0], c[3], c[1]));

        assertThat(sortOrders(c)).containsExactly(2, 4, 1, 3);
        assertThat(classes.list(academyId, Optional.empty()))
                .extracting(ClassDetail::id)
                .containsExactly(c[2], c[0], c[3], c[1]);
    }

    @Test
    void 빠진_반은_보낸_반_뒤에_기존_순서대로() {
        long[] c = fourOrdered(academyId);

        classes.reorder(academyId, List.of(c[3], c[1]));

        assertThat(sortOrders(c)).containsExactly(3, 2, 4, 1);
    }

    /** 지금 순서가 id 순과 다를 때(나·다·가·라) — 빠진 반을 id 순으로 붙이면 가 2·나 3·다 4가 된다 */
    @Test
    void 빠진_반은_id_순이_아니라_지금_순서대로_붙는다() {
        long[] c = fourOrdered(academyId);
        data.sortOrder(c[0], 30);
        data.sortOrder(c[1], 10);
        data.sortOrder(c[2], 20);

        classes.reorder(academyId, List.of(c[3]));

        assertThat(sortOrders(c)).containsExactly(4, 2, 3, 1);
    }

    @Test
    void 상태와_무관하게_학원의_모든_반이_대상() {
        long[] c = fourOrdered(academyId);
        jdbc.update("update `class` set status = 'finished' where id = ?", c[1]);
        jdbc.update("update `class` set status = 'archived' where id = ?", c[2]);

        classes.reorder(academyId, List.of(c[2], c[1]));

        assertThat(sortOrders(c)).containsExactly(3, 2, 1, 4);
    }

    @Test
    void 같은_순서를_다시_보내도_결과가_같다() {
        long[] c = fourOrdered(academyId);
        classes.reorder(academyId, List.of(c[1], c[0]));
        List<Integer> first = sortOrders(c);

        classes.reorder(academyId, List.of(c[1], c[0]));

        assertThat(sortOrders(c)).isEqualTo(first).containsExactly(2, 1, 3, 4);
    }

    @Test
    void 다른_학원_반이_섞이면_404이고_순서는_그대로() {
        long[] c = fourOrdered(academyId);
        long[] other = fourOrdered(otherAcademy);

        assertNotFound(() -> classes.reorder(academyId, List.of(c[1], other[0], c[0])));

        assertThat(sortOrders(c)).containsExactly(10, 20, 30, 40);
        assertThat(sortOrders(other)).containsExactly(10, 20, 30, 40);
    }

    @Test
    void 없는_반_id면_404이고_순서는_그대로() {
        long[] c = fourOrdered(academyId);

        assertNotFound(() -> classes.reorder(academyId, List.of(c[3], 999_999_999L)));

        assertThat(sortOrders(c)).containsExactly(10, 20, 30, 40);
    }

    @Test
    void 같은_반을_두_번_보내면_400이고_순서는_그대로() {
        long[] c = fourOrdered(academyId);

        assertThatThrownBy(() -> classes.reorder(academyId, List.of(c[3], c[0], c[3])))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
                    assertThat(e.field()).isEqualTo("classIds");
                });

        assertThat(sortOrders(c)).containsExactly(10, 20, 30, 40);
    }

    @Test
    void 다른_학원의_순서는_건드리지_않는다() {
        long[] c = fourOrdered(academyId);
        long[] other = fourOrdered(otherAcademy);

        classes.reorder(academyId, List.of(c[3], c[2], c[1], c[0]));

        assertThat(sortOrders(c)).containsExactly(4, 3, 2, 1);
        assertThat(sortOrders(other)).containsExactly(10, 20, 30, 40);
    }

    @Test
    void 첫_반의_순서는_1() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);

        entityManager.flush();
        assertThat(data.sortOrderOf(created.id())).isEqualTo(1);
    }

    @Test
    void 시작_회차를_주면_그_회차부터_진도표() {
        var lessons = books.findLessons("L2-B1").orElseThrow();

        ClassDetail created = classes.create(academyId, newClassFrom("L2-B1", 7, List.of(1, 3)), actor);

        assertThat(created.startLessonNumber()).isEqualTo(7);
        entityManager.flush();
        assertThat(jdbc.queryForObject(
                        "select start_lesson_number from `class` where id = ?", Integer.class, created.id()))
                .isEqualTo(7);
        List<SessionRow> rows = sessions.findByClass(created.id());
        List<LocalDate> expectedDates = ClassSchedule.dates(MONDAY, Weekdays.fromNumbers(List.of(1, 3)), 18);
        assertThat(rows).hasSize(18);
        assertThat(rows.get(0).seq()).isEqualTo(1);
        assertThat(rows.get(0).lessonId()).isEqualTo(lessons.lessonIdsByNumber().get(6));
        assertThat(rows.get(0).scheduledDate()).isEqualTo(MONDAY);
        assertThat(rows.get(17).seq()).isEqualTo(18);
        assertThat(rows.get(17).lessonId())
                .isEqualTo(lessons.lessonIdsByNumber().get(23));
        assertThat(rows.get(17).scheduledDate()).isEqualTo(expectedDates.get(17));
    }

    @Test
    void 마지막_회차부터_시작하면_진도표_1행() {
        var lessons = books.findLessons("L2-B1").orElseThrow();

        ClassDetail created = classes.create(academyId, newClassFrom("L2-B1", 24, List.of(1, 3)), actor);

        List<SessionRow> rows = sessions.findByClass(created.id());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).seq()).isEqualTo(1);
        assertThat(rows.get(0).lessonId()).isEqualTo(lessons.lessonIdsByNumber().get(23));
        assertThat(rows.get(0).scheduledDate()).isEqualTo(MONDAY);
    }

    @Test
    void 블랙_반은_진도표_순서_번호로_시작() {
        // 블랙 7번째 = 보충 1(교재 번호 7이 아니다). 시작 회차는 진도표 순서 번호
        ClassDetail created = classes.create(academyId, newClassFrom("K-B1", 7, List.of(1, 3)), actor);

        List<SessionRow> rows = sessions.findByClass(created.id());
        assertThat(rows).hasSize(22);
        assertThat(rows.get(0).lessonId())
                .isEqualTo(jdbc.queryForObject("select id from lesson where code = 'K-B1-S1'", Long.class));
    }

    @Test
    void 시작_회차가_범위_밖이면_반도_진도표도_안_생긴다() {
        int classesBefore = count("`class`");
        int sessionsBefore = count("class_session");
        int auditsBefore = count("audit_log");

        for (int start : List.of(0, -1, 25)) {
            assertValidation(
                    () -> classes.create(academyId, newClassFrom("L2-B1", start, List.of(1, 3)), actor),
                    "startLessonNumber");
        }
        assertValidation(
                () -> classes.create(academyId, newClassFrom("K-B1", 29, List.of(1, 3)), actor), "startLessonNumber");

        assertThat(count("`class`")).isEqualTo(classesBefore);
        assertThat(count("class_session")).isEqualTo(sessionsBefore);
        assertThat(count("audit_log")).isEqualTo(auditsBefore);
    }

    @Test
    void 요일과_시작_회차가_모두_틀리면_요일_오류_먼저() {
        assertValidation(() -> classes.create(academyId, newClassFrom("L2-B1", 25, List.of(8)), actor), "weekdays");
    }

    @Test
    void 블랙_반은_보충_회차를_포함한_진도표_28행() {
        var lessons = books.findLessons("K-B1").orElseThrow();

        ClassDetail created =
                classes.create(academyId, new NewClass("블랙 A반", lessons, 1, MONDAY, List.of(1, 3), Set.of()), actor);

        List<SessionRow> rows = sessions.findByClass(created.id());
        assertThat(rows).hasSize(28);
        assertThat(rows.get(6).lessonId()).isEqualTo(lessons.lessonIdsByNumber().get(6));
        assertThat(rows.get(6).lessonId())
                .isEqualTo(jdbc.queryForObject("select id from lesson where code = 'K-B1-S1'", Long.class));
        assertThat(rows.get(27).seq()).isEqualTo(28);
        assertThat(rows.get(27).scheduledDate())
                .isEqualTo(ClassSchedule.dates(MONDAY, Weekdays.fromNumbers(List.of(1, 3)), 28)
                        .get(27));
    }

    @Test
    void 시작_회차_칸은_기본_1이고_0은_거부() {
        // 칸을 넣지 않는 insert(V26 전 코드와 같은 모양) → 기본 1
        long classId = data.clazz(academyId, "L2-B1", "가반", "AAAA2222", "active");
        assertThat(jdbc.queryForObject("select start_lesson_number from `class` where id = ?", Integer.class, classId))
                .isEqualTo(1);

        // MySQL CHECK 위반(3819)은 Spring이 UncategorizedSQLException으로 넘긴다 — 제약 이름으로 확인
        assertThatThrownBy(() -> jdbc.update("update `class` set start_lesson_number = 0 where id = ?", classId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_class_start_lesson_number");
    }

    @Test
    void 반을_만들면_진도표_24행과_가입_코드가_생긴다() {
        clock.set(Instant.parse("2026-11-05T01:02:03.999Z"));
        var lessons = books.findLessons("L2-B1").orElseThrow();

        ClassDetail created = classes.create(academyId, newClass("  겨울 그린 A반  ", List.of(3, 1)), actor);

        assertThat(created.name()).isEqualTo("겨울 그린 A반");
        assertThat(created.bookId()).isEqualTo(lessons.bookId());
        assertThat(created.startDate()).isEqualTo(MONDAY);
        assertThat(created.startLessonNumber()).isEqualTo(1);
        assertThat(created.weekdays()).containsExactly(1, 3);
        assertThat(created.accessCode()).matches("[A-Z2-9]{8}");
        assertThat(created.codeIssuedAt()).isEqualTo(Instant.parse("2026-11-05T01:02:03Z"));
        assertThat(created.allowFutureLessons()).isFalse();
        assertThat(created.status()).isEqualTo(ClassStatus.ACTIVE);
        assertThat(created.studentCount()).isZero();
        assertThat(jdbc.queryForObject("select weekdays from `class` where id = ?", String.class, created.id()))
                .isEqualTo("1010000");

        List<SessionRow> rows = sessions.findByClass(created.id());
        List<LocalDate> expectedDates = ClassSchedule.dates(MONDAY, Weekdays.fromNumbers(List.of(1, 3)), 24);
        assertThat(rows).hasSize(24);
        for (int i = 0; i < 24; i++) {
            SessionRow row = rows.get(i);
            assertThat(row.seq()).isEqualTo(i + 1);
            assertThat(row.lessonId()).isEqualTo(lessons.lessonIdsByNumber().get(i));
            assertThat(row.scheduledDate()).isEqualTo(expectedDates.get(i));
            assertThat(row.status()).isEqualTo(SessionStatus.SCHEDULED);
        }
    }

    @Test
    void 만든_가입_코드로_입장할_반을_찾는다() {
        ClassDetail created = classes.create(academyId, newClass("A반", List.of(1)), actor);

        assertThat(accessCodes.findActiveClass(created.accessCode()))
                .contains(new AccessCodeLookup.Match(created.id(), academyId));
    }

    @Test
    void 가입_코드_존재는_상태와_학원에_무관() {
        String finishedCode = TestData.uniqueAccessCode();
        data.clazz(otherAcademy, "L2-B1", "끝난 반", finishedCode, "finished");

        assertThat(accessCodes.exists(finishedCode)).isTrue();
        assertThat(accessCodes.exists("ZZZZZZZZ")).isFalse();
    }

    @Test
    void 이름은_공백을_빼고_1자에서_50자() {
        assertValidation(() -> classes.create(academyId, newClass("   ", List.of(1)), actor), "name");
        assertValidation(() -> classes.create(academyId, newClass("가".repeat(51), List.of(1)), actor), "name");
        assertThat(classes.create(academyId, newClass("가".repeat(50), List.of(1)), actor)
                        .name())
                .hasSize(50);
    }

    @Test
    void 요일이_잘못되면_반도_진도표도_안_생긴다() {
        assertValidation(() -> classes.create(academyId, newClass("A반", List.of(8)), actor), "weekdays");

        assertThat(jdbc.queryForObject("select count(*) from `class` where academy_id = ?", Integer.class, academyId))
                .isZero();
    }

    @Test
    void 목록은_id_순이고_상태로_거른다() {
        long first =
                classes.create(academyId, newClass("A반", List.of(1)), actor).id();
        long second =
                classes.create(academyId, newClass("B반", List.of(2)), actor).id();
        classes.change(
                academyId,
                second,
                new ClassChange(Optional.empty(), Optional.of(ClassStatus.FINISHED), Optional.empty()),
                actor);
        classes.create(otherAcademy, newClass("다른 반", List.of(1)), actor);

        assertThat(classes.list(academyId, Optional.empty()))
                .extracting(ClassDetail::id)
                .containsExactly(first, second);
        assertThat(classes.list(academyId, Optional.of(ClassStatus.ACTIVE)))
                .extracting(ClassDetail::id)
                .containsExactly(first);
        assertThat(classes.list(academyId, Optional.of(ClassStatus.FINISHED)))
                .extracting(ClassDetail::id)
                .containsExactly(second);
    }

    @Test
    void 다른_학원_반은_404() {
        long other = classes.create(otherAcademy, newClass("다른 반", List.of(1)), actor)
                .id();
        ClassChange rename = new ClassChange(Optional.of("바꿈"), Optional.empty(), Optional.empty());

        assertNotFound(() -> classes.find(academyId, other));
        assertNotFound(() -> classes.change(academyId, other, rename, actor));
        assertNotFound(() -> classes.regenerateAccessCode(academyId, other));
        assertNotFound(() -> classes.find(academyId, -1L));
        assertThat(classes.find(otherAcademy, other).name()).isEqualTo("다른 반");
    }

    @Test
    void 빠진_칸은_바꾸지_않는다() {
        ClassDetail created = classes.create(academyId, newClass("A반", List.of(1)), actor);

        ClassDetail renamed = classes.change(
                academyId,
                created.id(),
                new ClassChange(Optional.of(" B반 "), Optional.empty(), Optional.empty()),
                actor);
        ClassDetail changed = classes.change(
                academyId,
                created.id(),
                new ClassChange(Optional.empty(), Optional.of(ClassStatus.ARCHIVED), Optional.of(true)),
                actor);

        assertThat(renamed.name()).isEqualTo("B반");
        assertThat(renamed.status()).isEqualTo(ClassStatus.ACTIVE);
        assertThat(changed.name()).isEqualTo("B반");
        assertThat(changed.status()).isEqualTo(ClassStatus.ARCHIVED);
        assertThat(changed.allowFutureLessons()).isTrue();
        assertThat(changed.accessCode()).isEqualTo(created.accessCode());
        assertValidation(
                () -> classes.change(
                        academyId,
                        created.id(),
                        new ClassChange(Optional.of(" "), Optional.empty(), Optional.empty()),
                        actor),
                "name");
    }

    @Test
    void 재발급하면_코드와_발급_시각이_바뀐다() {
        clock.set(Instant.parse("2026-11-05T01:00:00Z"));
        ClassDetail created = classes.create(academyId, newClass("A반", List.of(1)), actor);
        clock.set(Instant.parse("2026-11-06T09:30:15.500Z"));

        ClassDetail reissued = classes.regenerateAccessCode(academyId, created.id());

        assertThat(reissued.accessCode()).isNotEqualTo(created.accessCode()).matches("[A-Z2-9]{8}");
        assertThat(reissued.codeIssuedAt()).isEqualTo(Instant.parse("2026-11-06T09:30:15Z"));
        entityManager.flush();
        entityManager.clear();
        assertThat(accessCodes.exists(created.accessCode())).isFalse();
        ClassDetail reread = classes.find(academyId, created.id());
        assertThat(reread.accessCode()).isEqualTo(reissued.accessCode());
        assertThat(reread.weekdays()).as("DB 비트 문자열에서 다시 읽은 요일").containsExactly(1);
    }

    @Test
    void 학생_수는_현재_소속만() {
        ClassDetail created = classes.create(academyId, newClass("A반", List.of(1)), actor);
        long staying = data.student(academyId, "학생1");
        long left = data.student(academyId, "학생2");
        data.enroll(created.id(), staying);
        data.enroll(created.id(), left);
        data.leave(created.id(), left);

        assertThat(classes.find(academyId, created.id()).studentCount()).isEqualTo(1);
    }

    // 수업 요일 변경(ADR 0059). 월·수 반, 개강 2026-11-09(월): 11-09 · 11-11 · 11-16 · 11-18 · 11-23 …

    @Test
    void 요일을_바꾸면_기준_날짜_이후_진도표가_새_요일로() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        List<Long> lessonsBefore = sessions.findByClass(created.id()).stream()
                .map(SessionRow::lessonId)
                .toList();

        ClassDetail changed =
                classes.changeWeekdays(academyId, created.id(), List.of(5, 3), LocalDate.of(2026, 11, 11), actor);

        assertThat(changed.weekdays()).containsExactly(3, 5);
        assertThat(weekdaysBits(created.id())).isEqualTo("0010100");
        List<SessionRow> rows = sessions.findByClass(created.id());
        assertThat(rows).hasSize(24);
        assertThat(rows.stream().map(SessionRow::scheduledDate).limit(5))
                .as("11-09는 기준 날짜 전이라 그대로, 11-11부터 수·금")
                .containsExactly(
                        LocalDate.of(2026, 11, 9),
                        LocalDate.of(2026, 11, 11),
                        LocalDate.of(2026, 11, 13),
                        LocalDate.of(2026, 11, 18),
                        LocalDate.of(2026, 11, 20));
        assertThat(rows.stream().map(SessionRow::seq)).containsExactlyElementsOf(seqs(24));
        assertThat(rows.stream().map(SessionRow::lessonId)).as("회차 순서는 그대로").containsExactlyElementsOf(lessonsBefore);
        assertThat(rows.stream().skip(1).map(row -> row.scheduledDate().getDayOfWeek()))
                .containsOnly(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY);
    }

    @Test
    void 기준_날짜가_개강일_전이면_400이고_그대로() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        List<SessionRow> before = sessions.findByClass(created.id());

        assertValidation(
                () -> classes.changeWeekdays(academyId, created.id(), List.of(3, 5), MONDAY.minusDays(1), actor),
                "fromDate");

        assertUnchanged(created.id(), before);
        assertThat(classes.changeWeekdays(academyId, created.id(), List.of(3, 5), MONDAY, actor)
                        .weekdays())
                .as("개강일 당일은 된다")
                .containsExactly(3, 5);
        List<SessionRow> rows = sessions.findByClass(created.id());
        assertThat(rows.get(0).scheduledDate())
                .as("개강일(월)이 새 요일이 아니면 첫 행은 그 뒤 첫 수업일")
                .isEqualTo(LocalDate.of(2026, 11, 11));
        assertThat(rows.get(1).scheduledDate()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(classes.find(academyId, created.id()).startDate())
                .as("개강일 값은 그대로")
                .isEqualTo(MONDAY);
        classes.changeWeekdays(academyId, created.id(), List.of(3, 5), MONDAY, actor);
        assertThat(sessions.findByClass(created.id())).as("개강일을 다시 보내도 된다").isEqualTo(rows);
    }

    @Test
    void 요일이_잘못되면_요일_변경은_400이고_그대로() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        List<SessionRow> before = sessions.findByClass(created.id());

        for (List<Integer> bad : List.of(List.<Integer>of(), List.of(8), List.of(3, 3))) {
            assertValidation(() -> classes.changeWeekdays(academyId, created.id(), bad, MONDAY, actor), "weekdays");
        }

        assertUnchanged(created.id(), before);
    }

    @Test
    void 다른_학원_반의_요일은_못_바꾼다_404() {
        ClassDetail other = classes.create(otherAcademy, newClass("다른 반", List.of(1, 3)), actor);
        List<SessionRow> before = sessions.findByClass(other.id());

        assertNotFound(() -> classes.changeWeekdays(academyId, other.id(), List.of(3, 5), MONDAY, actor));

        assertUnchanged(other.id(), before);
    }

    @Test
    void 사용_기간_밖이면_요일_변경은_403이고_그대로() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        List<SessionRow> before = sessions.findByClass(created.id());
        clock.set(Instant.parse("2026-11-16T03:00:00Z"));
        data.enforceLicenses(academyId);
        data.license(academyId, "L2-B1", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 10, 31), 30);
        // 반을 만들 때 읽힌 학원 엔티티(사용권 적용 안 함)를 비운다 — JDBC로 바꾼 값을 다시 읽게
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> classes.changeWeekdays(academyId, created.id(), List.of(3, 5), MONDAY, actor))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ClassErrorCode.LICENSE_INACTIVE));

        assertUnchanged(created.id(), before);
    }

    @Test
    void 요일_변경_감사는_전후_요일과_기준_날짜이고_바뀐_것이_없으면_남기지_않는다() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        LocalDate from = LocalDate.of(2026, 11, 11);

        classes.changeWeekdays(academyId, created.id(), List.of(3, 5), from, actor);

        List<Map<String, Object>> audits = weekdaysAudits(created.id());
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0)).containsEntry("actor_id", actor.userId());
        String detail = (String) audits.get(0).get("detail");
        assertThat(JsonPath.<List<Integer>>read(detail, "$.from")).containsExactly(1, 3);
        assertThat(JsonPath.<List<Integer>>read(detail, "$.to")).containsExactly(3, 5);
        assertThat(JsonPath.<String>read(detail, "$.fromDate")).isEqualTo("2026-11-11");
        assertThat(JsonPath.<String>read(detail, "$.role")).isEqualTo("admin");
        assertThat(JsonPath.<Integer>read(detail, "$.moved"))
                .as("2행부터 23행 중 날짜가 달라진 행: 월→금으로 간 3·5·…·23행(수요일 행은 그대로)")
                .isEqualTo(11);

        classes.changeWeekdays(academyId, created.id(), List.of(3, 5), from, actor);

        assertThat(weekdaysAudits(created.id())).as("같은 요청을 다시 — 요일도 진도표도 그대로").hasSize(1);
    }

    @Test
    void 같은_요일을_보내도_흩어진_날짜는_요일대로_돌아가고_감사를_남긴다() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        jdbc.update(
                "update class_session set scheduled_date = ? where class_id = ? and seq = 2",
                LocalDate.of(2026, 11, 12),
                created.id());

        classes.changeWeekdays(academyId, created.id(), List.of(1, 3), MONDAY, actor);

        assertThat(sessions.findByClass(created.id()).get(1).scheduledDate()).isEqualTo(LocalDate.of(2026, 11, 11));
        List<Map<String, Object>> audits = weekdaysAudits(created.id());
        assertThat(audits).hasSize(1);
        assertThat(JsonPath.<Integer>read((String) audits.get(0).get("detail"), "$.moved"))
                .isEqualTo(1);
    }

    @Test
    void 기준_날짜_이후_수업_행이_없어도_요일은_바뀌고_감사를_남긴다() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        List<SessionRow> before = sessions.findByClass(created.id());
        LocalDate afterLast = before.get(before.size() - 1).scheduledDate().plusDays(1);

        ClassDetail changed = classes.changeWeekdays(academyId, created.id(), List.of(3, 5), afterLast, actor);

        assertThat(changed.weekdays()).containsExactly(3, 5);
        assertThat(weekdaysBits(created.id())).isEqualTo("0010100");
        assertThat(sessions.findByClass(created.id())).as("옮길 행이 없다").isEqualTo(before);
        List<Map<String, Object>> audits = weekdaysAudits(created.id());
        assertThat(audits).hasSize(1);
        String detail = (String) audits.get(0).get("detail");
        assertThat(JsonPath.<List<Integer>>read(detail, "$.from")).containsExactly(1, 3);
        assertThat(JsonPath.<List<Integer>>read(detail, "$.to")).containsExactly(3, 5);
        assertThat(JsonPath.<Integer>read(detail, "$.moved"))
                .as("요일만 바뀐 건은 0으로 구분")
                .isZero();
    }

    @Test
    void 요일을_바꾼_뒤_휴강_밀기는_새_요일() {
        ClassDetail created = classes.create(academyId, newClass("가반", List.of(1, 3)), actor);
        classes.changeWeekdays(academyId, created.id(), List.of(3, 5), MONDAY, actor);

        List<ScheduleEntry> entries = schedules.cancel(academyId, created.id(), 24, null, true, MONDAY);

        assertThat(entries).hasSize(25);
        assertThat(entries.get(24).scheduledDate().getDayOfWeek()).isIn(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY);
    }

    private String weekdaysBits(long classId) {
        entityManager.flush();
        return jdbc.queryForObject("select weekdays from `class` where id = ?", String.class, classId);
    }

    private List<Map<String, Object>> weekdaysAudits(long classId) {
        entityManager.flush();
        return jdbc.queryForList(
                "select actor_id, detail from audit_log where target_id = ? and action = 'CLASS_WEEKDAYS_CHANGE'"
                        + " order by id",
                classId);
    }

    /** 요일 값(월·수)·진도표·요일 변경 감사가 그대로인지 */
    private void assertUnchanged(long classId, List<SessionRow> before) {
        assertThat(weekdaysBits(classId)).isEqualTo("1010000");
        assertThat(sessions.findByClass(classId)).isEqualTo(before);
        assertThat(weekdaysAudits(classId)).isEmpty();
    }

    private static List<Integer> seqs(int count) {
        return IntStream.rangeClosed(1, count).boxed().toList();
    }

    private static void assertValidation(Runnable action, String field) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
            assertThat(e.field()).isEqualTo(field);
        });
    }

    private static void assertNotFound(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }
}
