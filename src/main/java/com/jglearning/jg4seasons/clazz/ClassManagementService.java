package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.clazz.api.ClassChange;
import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.clazz.api.NewClass;
import com.jglearning.jg4seasons.clazz.persistence.AccessCodeLookup;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore.NewSessionRow;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore.SessionWrite;
import com.jglearning.jg4seasons.content.api.BookLessons;
import com.jglearning.jg4seasons.infra.audit.AuditAction;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import com.jglearning.jg4seasons.infra.audit.AuditLogger;
import com.jglearning.jg4seasons.infra.audit.AuditTarget;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ClassManagementService implements ClassManagement {

    private final ClassRepository classes;
    private final EnrollmentRepository enrollments;
    private final ClassSessionStore sessions;
    private final AccessCodeLookup accessCodes;
    private final AccessCodeGenerator codeGenerator;
    private final AcademyDirectory academies;
    private final LicenseGuard license;
    private final ClassTeachersService teachers;
    private final AuditLogger auditLogger;
    private final Clock clock;

    ClassManagementService(
            ClassRepository classes,
            EnrollmentRepository enrollments,
            ClassSessionStore sessions,
            AccessCodeLookup accessCodes,
            AccessCodeGenerator codeGenerator,
            AcademyDirectory academies,
            LicenseGuard license,
            ClassTeachersService teachers,
            AuditLogger auditLogger,
            Clock clock) {
        this.teachers = teachers;
        this.auditLogger = auditLogger;
        this.classes = classes;
        this.enrollments = enrollments;
        this.sessions = sessions;
        this.accessCodes = accessCodes;
        this.codeGenerator = codeGenerator;
        this.academies = academies;
        this.license = license;
        this.clock = clock;
    }

    @Override
    public ClassDetail create(long academyId, NewClass newClass, AuditActor actor) {
        String name = cleanName(newClass.name());
        Weekdays weekdays = Weekdays.fromNumbers(newClass.weekdays());
        BookLessons lessons = newClass.lessons();
        if (lessons.count() == 0) {
            throw new IllegalArgumentException("회차 id가 없다");
        }
        if (!lessons.hasNumber(newClass.startLessonNumber())) {
            throw ApiException.validation("startLessonNumber", ClassManagement.startLessonMessage(lessons.count()));
        }
        // 진도표 = 시작 회차부터 권의 끝 회차까지(ADR 0058). 시작 회차 1이면 권의 회차 수만큼(블랙 28, 그 밖 24 — ADR-27). 앞 회차는 행을 만들지 않는다
        List<Long> lessonIds = lessons.lessonIdsFrom(newClass.startLessonNumber());
        // 입력 검사(400) 다음, 쓰기 전. 시작 전에는 개강 준비로 만들 수 있다(ADR 0031)
        license.requirePreparation(academyId, newClass.lessons().bookId(), today(academyId));

        Clazz clazz = classes.save(Clazz.create(
                academyId,
                newClass.lessons().bookId(),
                name,
                newClass.startDate(),
                newClass.startLessonNumber(),
                weekdays,
                codeGenerator.next(accessCodes::exists),
                issuedAt(),
                // 목록 맨 뒤(ADR 0061). 호출자가 잡은 학원 잠금 뒤의 읽기라 동시 생성·순서 저장과 값이 겹치지 않는다
                classes.maxSortOrder(academyId) + 1));

        List<LocalDate> dates = ClassSchedule.dates(newClass.startDate(), weekdays, lessonIds.size());
        List<NewSessionRow> rows = new ArrayList<>(lessonIds.size());
        for (int i = 0; i < lessonIds.size(); i++) {
            rows.add(new NewSessionRow(i + 1, lessonIds.get(i), dates.get(i)));
        }
        sessions.insertScheduled(clazz.getId(), rows);
        // 담당 교사는 변경과 같은 내부 메서드로 넣는다(검증·반영 한 벌). 새 반이라 감사는 CLASS_CREATE 한 건 — 담당 변경 기록은 따로 없음(ADR 0056)
        teachers.applyTeachersOf(clazz.getId(), newClass.teacherIds());
        auditLogger.record(
                academyId,
                actor.userId(),
                AuditAction.CLASS_CREATE,
                AuditTarget.CLASS,
                clazz.getId(),
                Map.of("teacherIds", List.copyOf(newClass.teacherIds()), "role", actor.role()));
        return toDetail(clazz);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClassDetail> list(long academyId, Optional<ClassStatus> status) {
        List<Clazz> found = status.map(s -> classes.findByAcademyIdAndStatusOrderBySortOrderAscIdAsc(academyId, s))
                .orElseGet(() -> classes.findByAcademyIdOrderBySortOrderAscIdAsc(academyId));
        return found.stream().map(this::toDetail).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ClassDetail find(long academyId, long classId) {
        return toDetail(classes.findByAcademyIdAndId(academyId, classId).orElseThrow(ClassManagementService::notFound));
    }

    @Override
    public ClassDetail change(long academyId, long classId, ClassChange change, AuditActor actor) {
        Clazz clazz = lockClass(academyId, classId);
        ClassStatus before = clazz.getStatus();
        boolean reactivating =
                change.status().filter(s -> s == ClassStatus.ACTIVE).isPresent()
                        && clazz.getStatus() != ClassStatus.ACTIVE;
        if (reactivating) {
            // 끝난 반을 되살리면 그 반 학생이 다시 학습한다 — 등록과 같은 사용권 확인(ADR 0031). 바꾸기 전에 본다
            license.requirePreparation(academyId, clazz.getBookId(), today(academyId));
            license.requireSeats(
                    academyId,
                    clazz.getBookId(),
                    enrollments.findByClassIdAndLeftAtIsNullOrderByStudentIdAsc(clazz.getId()).stream()
                            .map(Enrollment::getStudentId)
                            .toList());
        }
        change.name().map(ClassManagementService::cleanName).ifPresent(clazz::rename);
        change.status().ifPresent(clazz::changeStatus);
        change.allowFutureLessons().ifPresent(clazz::allowFutureLessons);
        if (clazz.getStatus() != before) {
            auditLogger.record(
                    academyId,
                    actor.userId(),
                    AuditAction.CLASS_STATUS_CHANGE,
                    AuditTarget.CLASS,
                    classId,
                    Map.of("from", before.value(), "to", clazz.getStatus().value(), "role", actor.role()));
        }
        return toDetail(clazz);
    }

    @Override
    public ClassDetail changeWeekdays(
            long academyId, long classId, List<Integer> weekdays, LocalDate fromDate, AuditActor actor) {
        Objects.requireNonNull(fromDate, "fromDate");
        Weekdays changed = Weekdays.fromNumbers(weekdays);
        Clazz clazz = lockClass(academyId, classId);
        // 지금 요일은 잠금 읽기로: 잠금 조회는 먼저 읽힌 엔티티를 새로 고치지 않는다. 엔티티 값과 다르면 학원 잠금 전에 반을 읽은 호출자 —
        // 그대로 가면 엔티티 값과 같은 요일을 보냈을 때 요일 저장이 빠지고 진도표만 바뀌므로 중단한다
        List<Integer> before = Weekdays.fromLockedBits(classes.findWeekdaysForUpdate(academyId, classId), classId)
                .numbers();
        if (!before.equals(clazz.getWeekdays().numbers())) {
            throw new IllegalStateException("반을 잠그기 전에 읽은 요일이 지금 값과 다르다(학원 잠금 뒤에 불러야 한다): class " + classId);
        }
        // 진도표 편집(4.6·4.7)과 같은 사용권 확인(ADR 0031)
        license.requirePreparation(academyId, clazz.getBookId(), today(academyId));
        // 잠금 읽기: 이 트랜잭션이 범위 확인 때 시작한 스냅숏이 아니라, 그사이 커밋된 진도표 편집까지 본다
        List<ScheduleEdit.Row> rows = sessions.findByClassForUpdate(clazz.getId()).stream()
                .map(row ->
                        new ScheduleEdit.Row(row.id(), row.lessonId(), row.scheduledDate(), row.status(), row.note()))
                .toList();
        // fromDate가 반 시작일 전이면 여기서 400(쓰기 전)
        List<ScheduleEdit.Row> result = ScheduleEdit.changeWeekdays(rows, fromDate, changed, clazz.getStartDate());
        boolean scheduleChanged = !result.equals(rows);
        if (scheduleChanged) {
            sessions.replace(
                    clazz.getId(),
                    result.stream()
                            .map(row ->
                                    new SessionWrite(row.id(), row.lessonId(), row.date(), row.status(), row.note()))
                            .toList());
        }
        clazz.changeWeekdays(changed);
        if (scheduleChanged || !before.equals(changed.numbers())) {
            auditLogger.record(
                    academyId,
                    actor.userId(),
                    AuditAction.CLASS_WEEKDAYS_CHANGE,
                    AuditTarget.CLASS,
                    classId,
                    Map.of(
                            "from", before,
                            "to", changed.numbers(),
                            "fromDate", fromDate.toString(),
                            "moved", movedCount(rows, result),
                            "role", actor.role()));
        }
        return toDetail(clazz);
    }

    @Override
    public ClassDetail regenerateAccessCode(long academyId, long classId) {
        Clazz clazz = lockClass(academyId, classId);
        clazz.reissueAccessCode(codeGenerator.next(accessCodes::exists), issuedAt());
        return toDetail(clazz);
    }

    /** 재배치로 날짜가 달라진 행 수(행 id로 짝지음). 요일만 바뀌고 진도표는 그대로인 건을 감사에서 구분한다 */
    private static int movedCount(List<ScheduleEdit.Row> before, List<ScheduleEdit.Row> after) {
        Map<Long, LocalDate> dates = new HashMap<>();
        before.forEach(row -> dates.put(row.id(), row.date()));
        return (int) after.stream()
                .filter(row -> !row.date().equals(dates.get(row.id())))
                .count();
    }

    @Override
    public void reorder(long academyId, List<Long> classIds) {
        // 상태 무관 전부 — 끝난 반·보관 반도 순서를 가진다. 호출자가 잡은 학원 잠금 뒤의 읽기
        List<Clazz> current = classes.findByAcademyIdOrderBySortOrderAscIdAsc(academyId);
        List<Long> arranged;
        try {
            arranged = ClassOrder.arrange(current.stream().map(Clazz::getId).toList(), classIds);
        } catch (ClassOrder.Duplicate e) {
            throw ApiException.validation("classIds", "같은 반이 두 번 들어 있어요");
        } catch (ClassOrder.Unknown e) {
            throw notFound();
        }
        Map<Long, Clazz> byId = current.stream().collect(Collectors.toMap(Clazz::getId, Function.identity()));
        for (int i = 0; i < arranged.size(); i++) {
            byId.get(arranged.get(i)).moveTo(i + 1);
        }
    }

    private Clazz lockClass(long academyId, long classId) {
        return classes.findByAcademyIdAndIdForUpdate(academyId, classId).orElseThrow(ClassManagementService::notFound);
    }

    /** DATETIME은 초 단위 반올림 — 내림해 저장해 실제보다 늦은 시각이 되지 않게 */
    private Instant issuedAt() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw ApiException.validation("name", "반 이름은 1~" + NAME_MAX + "자예요");
        }
        return name;
    }

    /** 학원 타임존 오늘 */
    private LocalDate today(long academyId) {
        return LocalDate.now(clock.withZone(academies.zoneOf(academyId)));
    }

    private static ApiException notFound() {
        // 다른 학원 반·없는 반 — 존재를 드러내지 않게 404(API 명세 §0.3)
        return new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
    }

    private ClassDetail toDetail(Clazz clazz) {
        return new ClassDetail(
                clazz.getId(),
                clazz.getName(),
                clazz.getBookId(),
                clazz.getStartDate(),
                clazz.getStartLessonNumber(),
                clazz.getWeekdays().numbers(),
                clazz.getAccessCode(),
                clazz.getCodeIssuedAt(),
                clazz.isAllowFutureLessons(),
                clazz.getStatus(),
                enrollments.countByClassIdAndLeftAtIsNull(clazz.getId()));
    }
}
