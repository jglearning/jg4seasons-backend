package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.academy.api.BookLicenses;
import com.jglearning.jg4seasons.clazz.api.ClassSchedules;
import com.jglearning.jg4seasons.clazz.api.ScheduleChange;
import com.jglearning.jg4seasons.clazz.api.ScheduleEntry;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore.SessionWrite;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 진도표 조회·편집(ADR 0030). class_session에는 academy_id가 없어, 반을 학원 범위로 찾은 뒤에만 읽고 쓴다. */
@Service
@Transactional(readOnly = true)
class ClassSchedulesService implements ClassSchedules {

    private final ClassRepository classes;
    private final ClassSessionStore sessions;
    private final BookLicenses licenses;

    ClassSchedulesService(ClassRepository classes, ClassSessionStore sessions, BookLicenses licenses) {
        this.classes = classes;
        this.sessions = sessions;
        this.licenses = licenses;
    }

    @Override
    public List<ScheduleEntry> schedule(long academyId, long classId, LocalDate today) {
        Clazz clazz = classes.findByAcademyIdAndId(academyId, classId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요"));
        return sessions.findByClass(clazz.getId()).stream()
                .map(row -> new ScheduleEntry(
                        row.seq(),
                        row.lessonId(),
                        row.scheduledDate(),
                        SessionStatusRule.shown(row.status(), row.scheduledDate(), today),
                        row.note()))
                .toList();
    }

    @Override
    @Transactional
    public List<ScheduleEntry> reschedule(
            long academyId, long classId, int seq, ScheduleChange change, LocalDate today) {
        return edit(
                academyId,
                classId,
                today,
                (rows, weekdays, classStart) -> ScheduleEdit.reschedule(
                        rows,
                        seq,
                        change.scheduledDate(),
                        change.note(),
                        change.shiftFollowing(),
                        weekdays,
                        classStart));
    }

    @Override
    @Transactional
    public List<ScheduleEntry> cancel(
            long academyId, long classId, int seq, String note, boolean shiftFollowing, LocalDate today) {
        return edit(
                academyId,
                classId,
                today,
                (rows, weekdays, classStart) -> ScheduleEdit.cancel(rows, seq, note, shiftFollowing, weekdays));
    }

    /** 편집 규칙 하나(ScheduleEdit.cancel·reschedule) */
    private interface Edit {
        List<ScheduleEdit.Row> apply(List<ScheduleEdit.Row> rows, Weekdays weekdays, LocalDate classStart);
    }

    /**
     * 같은 반 편집은 반 행 잠금으로 줄 세운다: 잠금(학원 범위, 없으면 404) → 그 권 사용 기간(시작 전·기간 안이 아니면 403, 메모만 바꿔도 — ADR 0031) → 진도표 잠금 읽기(최신 행 — 앞선 일반 읽기 스냅숏이 아니라) → 요일 잠금 읽기 → 규칙 → 바뀌었으면 쓰기.
     * 결과 목록의 순서가 새 seq
     */
    private List<ScheduleEntry> edit(long academyId, long classId, LocalDate today, Edit edit) {
        Clazz clazz = classes.findByAcademyIdAndIdForUpdate(academyId, classId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요"));
        if (!licenses.statusOf(academyId, clazz.getBookId(), today).allowsPreparation()) {
            throw new ApiException(ClassErrorCode.LICENSE_INACTIVE, "사용 기간이 아니에요");
        }
        List<ScheduleEdit.Row> rows = sessions.findByClassForUpdate(clazz.getId()).stream()
                .map(row ->
                        new ScheduleEdit.Row(row.id(), row.lessonId(), row.scheduledDate(), row.status(), row.note()))
                .toList();
        // 요일은 반 엔티티가 아니라 잠금 읽기로(ADR 0059): 범위 확인 때 먼저 읽힌 엔티티에는 그 뒤 커밋된 요일 변경이 없다
        Weekdays weekdays = classes.findWeekdaysForUpdate(academyId, classId)
                .map(Weekdays::fromBits)
                .orElseThrow(() -> new IllegalStateException("잠근 반의 요일을 읽지 못했다: class " + classId));
        List<ScheduleEdit.Row> result = edit.apply(rows, weekdays, clazz.getStartDate());
        if (!result.equals(rows)) {
            sessions.replace(
                    clazz.getId(),
                    result.stream()
                            .map(row ->
                                    new SessionWrite(row.id(), row.lessonId(), row.date(), row.status(), row.note()))
                            .toList());
        }
        // 응답 상태만 계산값 — 위 쓰기·비교는 저장 상태 그대로
        List<ScheduleEntry> entries = new ArrayList<>(result.size());
        for (int i = 0; i < result.size(); i++) {
            ScheduleEdit.Row row = result.get(i);
            entries.add(new ScheduleEntry(
                    i + 1,
                    row.lessonId(),
                    row.date(),
                    SessionStatusRule.shown(row.status(), row.date(), today),
                    row.note()));
        }
        return entries;
    }
}
