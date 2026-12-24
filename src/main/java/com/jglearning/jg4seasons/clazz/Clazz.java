package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.infra.persistence.AcademyScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;

/** 반(class 테이블). 권·개강일·시작 회차는 만들 때만 정한다(새 반으로). 요일은 진도표 재배치와 함께만 바꾼다(ADR 0059). */
@Entity
@Table(name = "`class`")
public class Clazz implements AcademyScoped {

    /**
     * 반 목록 순서: 순서 값, 같으면 id(ADR 0061). 같은 기준이 두 곳에 더 있다 — 리포지토리의 …OrderBySortOrderAscIdAsc, 교사 담당 반 SQL
     * (persistence.ClassTeacherStore.classIdsOf). 바꾸면 셋 다(ClassListOrderTest가 세 경로를 함께 본다)
     */
    static final Comparator<Clazz> LIST_ORDER =
            Comparator.comparingInt(Clazz::getSortOrder).thenComparing(Clazz::getId);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "academy_id", nullable = false)
    private Long academyId;

    @Column(name = "book_id", nullable = false)
    private Long bookId;

    @Column(nullable = false)
    private String name;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    /** 진도표 1행의 회차 번호(lesson.number, 1~권의 회차 수). 만든 뒤 바꾸지 않는다(ADR 0058) */
    @Column(name = "start_lesson_number", nullable = false, columnDefinition = "tinyint")
    private int startLessonNumber;

    /** 월~일 7자 비트 문자열(Weekdays) */
    @Column(nullable = false, columnDefinition = "varchar(7)")
    private String weekdays;

    @Column(name = "access_code", nullable = false, columnDefinition = "char(8)")
    private String accessCode;

    @Column(name = "code_issued_at", nullable = false)
    private Instant codeIssuedAt;

    @Column(name = "allow_future_lessons", nullable = false)
    private boolean allowFutureLessons;

    @Convert(converter = ClassStatusConverter.class)
    @Column(nullable = false, columnDefinition = "enum('active','finished','archived')")
    private ClassStatus status;

    /** 학원 반 목록 순서(작은 값이 앞, 같으면 id 순 — ADR 0061). 같은 값이 있을 수 있다 */
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected Clazz() {}

    /** 새 활성 반. 이름·요일·시작 회차 검사와 코드 발급, 목록 순서(학원 최댓값 + 1)는 호출자(ClassManagementService)가 끝낸 값 */
    static Clazz create(
            long academyId,
            long bookId,
            String name,
            LocalDate startDate,
            int startLessonNumber,
            Weekdays weekdays,
            String accessCode,
            Instant codeIssuedAt,
            int sortOrder) {
        Clazz clazz = new Clazz();
        clazz.sortOrder = sortOrder;
        clazz.academyId = academyId;
        clazz.bookId = bookId;
        clazz.name = name;
        clazz.startDate = startDate;
        clazz.startLessonNumber = startLessonNumber;
        clazz.weekdays = weekdays.bits();
        clazz.accessCode = accessCode;
        clazz.codeIssuedAt = codeIssuedAt;
        clazz.allowFutureLessons = false;
        clazz.status = ClassStatus.ACTIVE;
        return clazz;
    }

    void rename(String name) {
        this.name = name;
    }

    void changeStatus(ClassStatus status) {
        this.status = status;
    }

    void allowFutureLessons(boolean allow) {
        this.allowFutureLessons = allow;
    }

    /** 진도표 재배치와 같은 트랜잭션에서만 부른다(ClassManagementService.changeWeekdays, ADR 0059) */
    void changeWeekdays(Weekdays weekdays) {
        this.weekdays = weekdays.bits();
    }

    /** 목록 순서 값을 바꾼다. 학원 반 전체를 통째로 다시 매길 때만 부른다(ClassManagementService.reorder, ADR 0061) */
    void moveTo(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    void reissueAccessCode(String accessCode, Instant issuedAt) {
        this.accessCode = accessCode;
        this.codeIssuedAt = issuedAt;
    }

    public Long getId() {
        return id;
    }

    @Override
    public Long getAcademyId() {
        return academyId;
    }

    public Long getBookId() {
        return bookId;
    }

    public String getName() {
        return name;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public int getStartLessonNumber() {
        return startLessonNumber;
    }

    Weekdays getWeekdays() {
        return Weekdays.fromBits(weekdays);
    }

    public String getAccessCode() {
        return accessCode;
    }

    public Instant getCodeIssuedAt() {
        return codeIssuedAt;
    }

    public boolean isAllowFutureLessons() {
        return allowFutureLessons;
    }

    public ClassStatus getStatus() {
        return status;
    }

    public int getSortOrder() {
        return sortOrder;
    }
}
