package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.clazz.api.ClassTeachers;
import com.jglearning.jg4seasons.clazz.persistence.ClassTeacherStore;
import com.jglearning.jg4seasons.infra.audit.AuditAction;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import com.jglearning.jg4seasons.infra.audit.AuditLogger;
import com.jglearning.jg4seasons.infra.audit.AuditTarget;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ClassTeachersService implements ClassTeachers {

    private final ClassTeacherStore store;
    private final ClassRepository classes;
    private final AuditLogger auditLogger;

    ClassTeachersService(ClassTeacherStore store, ClassRepository classes, AuditLogger auditLogger) {
        this.store = store;
        this.classes = classes;
        this.auditLogger = auditLogger;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> classIdsOf(long academyId, long teacherId) {
        return store.classIdsOf(academyId, teacherId);
    }

    @Override
    public void replace(long academyId, long teacherId, Set<Long> classIds, AuditActor actor) {
        Set<Long> ids = new TreeSet<>(classIds);
        if (store.countClassesInAcademy(academyId, ids) != ids.size()) {
            throw notFound();
        }
        Set<Long> before = new TreeSet<>(store.classIdsOf(academyId, teacherId));
        store.deleteInAcademy(academyId, teacherId);
        ids.forEach(classId -> store.insert(classId, teacherId));
        // 바뀐 반마다 한 건(반 기준 기록 — 반 화면에서 바꾼 것과 같은 모양)
        Set<Long> touched = new TreeSet<>(before);
        touched.addAll(ids);
        for (Long classId : touched) {
            boolean added = !before.contains(classId) && ids.contains(classId);
            boolean removed = before.contains(classId) && !ids.contains(classId);
            if (added || removed) {
                record(
                        academyId,
                        classId,
                        added ? List.of(teacherId) : List.of(),
                        removed ? List.of(teacherId) : List.of(),
                        actor);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> teacherIdsOf(long academyId, long classId) {
        classes.findByAcademyIdAndId(academyId, classId).orElseThrow(ClassTeachersService::notFound);
        return store.teacherIdsOf(classId);
    }

    @Override
    public void replaceTeachersOf(long academyId, long classId, Set<Long> teacherIds, AuditActor actor) {
        // 반 행 잠금 → 같은 반 동시 변경을 줄 세운다
        classes.findByAcademyIdAndIdForUpdate(academyId, classId).orElseThrow(ClassTeachersService::notFound);
        Change change = applyTeachersOf(classId, teacherIds);
        if (!change.added().isEmpty() || !change.removed().isEmpty()) {
            record(academyId, classId, change.added(), change.removed(), actor);
        }
    }

    /**
     * 반의 담당 교사를 wanted로 맞춘다. 범위 delete 대신 차이만 PK로 반영해 gap lock 교착을 피한다. 반 행은 호출자가 잠그거나(변경) 같은 트랜잭션에서 막 만든
     * 것(생성 — ClassManagementService.create). 감사는 호출자가 남긴다(생성은 CLASS_CREATE 한 건)
     */
    Change applyTeachersOf(long classId, Set<Long> wanted) {
        Set<Long> current = new TreeSet<>(store.teacherIdsOfForUpdate(classId));
        Set<Long> target = new TreeSet<>(wanted);
        List<Long> removed = current.stream().filter(id -> !target.contains(id)).toList();
        List<Long> added = target.stream().filter(id -> !current.contains(id)).toList();
        removed.forEach(id -> store.delete(classId, id));
        added.forEach(id -> store.insert(classId, id));
        return new Change(added, removed);
    }

    /** 담당 교사 차이(오름차순) */
    record Change(List<Long> added, List<Long> removed) {}

    private void record(long academyId, long classId, List<Long> added, List<Long> removed, AuditActor actor) {
        auditLogger.record(
                academyId,
                actor.userId(),
                AuditAction.CLASS_TEACHERS_CHANGE,
                AuditTarget.CLASS,
                classId,
                Map.of("added", added, "removed", removed, "role", actor.role()));
    }

    private static ApiException notFound() {
        // 다른 학원 반·없는 반 — 존재를 드러내지 않게 404(API 명세 §0.3)
        return new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
    }
}
