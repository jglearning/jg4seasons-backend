package com.jglearning.jg4seasons.admin;

import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongPredicate;

/**
 * 관리자 반·학생 화면의 관리 범위(ADR 0056). 관리자는 학원 전체, 교사는 담당 반(class_teacher, 반 상태 무관). 범위 밖 반·학생은 404 — 존재를 드러내지
 * 않는다(03 §0.3). 학원 경계(다른 학원 반·학생 404)는 범위가 아니라 각 api가 academyId로 지킨다. {@link ManageScopes#of}가 요청마다 학원 잠금 뒤에 만든다
 */
public sealed interface ManageScope permits ManageScope.WholeAcademy, ManageScope.OwnClasses {

    long academyId();

    long actorId();

    /** 감사 detail의 role 값: admin·teacher(요청 때 DB의 지금 역할) */
    String role();

    /** 감사 행위자(actorId·role) — 역할 문자열을 박지 않고 범위에서 꺼낸다 */
    default AuditActor auditActor() {
        return new AuditActor(actorId(), role());
    }

    /** 반을 다룰 수 있는가. 아니면 404 */
    void requireClass(long classId);

    /** 개인 코드 평문을 돌려주는 반 경로(등록·카드 보기·여러 명 재발급). 교사는 진행 중 담당 반만(ADR 0054·0056). 아니면 404 */
    void requireCodeClass(long classId);

    /** 학생을 다룰 수 있는가. 교사는 지금 소속 반 중 하나가 담당 반인 학생만. 아니면 404 */
    void requireStudent(long studentId);

    /** 범위 안 반만, 순서 유지 */
    List<ClassDetail> filterClasses(List<ClassDetail> classes);

    /** 학원 전체 대상 조회(학생 찾기)를 좁힐 반: 관리자는 empty(좁히지 않음), 교사는 담당 반 */
    Optional<Set<Long>> classIdsInScope();

    /** 새 반의 담당 교사: 관리자는 그대로, 교사는 자기를 더한다. 둘 다 오름차순·변경 불가 복사본 */
    Set<Long> withCreator(Set<Long> teacherIds);

    private static Set<Long> sortedCopy(Set<Long> ids) {
        return java.util.Collections.unmodifiableSet(new TreeSet<>(ids));
    }

    /** 활성 관리자: 학원 전체 */
    record WholeAcademy(long academyId, long actorId) implements ManageScope {
        @Override
        public String role() {
            return "admin";
        }

        @Override
        public void requireClass(long classId) {}

        @Override
        public void requireCodeClass(long classId) {}

        @Override
        public void requireStudent(long studentId) {}

        @Override
        public List<ClassDetail> filterClasses(List<ClassDetail> classes) {
            return classes;
        }

        @Override
        public Optional<Set<Long>> classIdsInScope() {
            return Optional.empty();
        }

        @Override
        public Set<Long> withCreator(Set<Long> teacherIds) {
            return sortedCopy(teacherIds);
        }
    }

    /**
     * 활성 교사: 담당 반. activeClassIds는 그중 진행 중 반(평문 응답 범위). taughtStudent는 학생의 지금 소속 중 담당 반이 있는가(clazz.api.ClassRoster.
     * isTaughtBy). classIds는 만든 시점의 값이고 taughtStudent는 부를 때마다 지금 DB를 읽는다 — 학원 잠금 뒤에 만든 범위(쓰기 경로)에서만 둘이 같은 시점
     */
    record OwnClasses(
            long academyId, long actorId, Set<Long> classIds, Set<Long> activeClassIds, LongPredicate taughtStudent)
            implements ManageScope {

        public OwnClasses {
            classIds = Set.copyOf(classIds);
            activeClassIds = Set.copyOf(activeClassIds);
            if (!classIds.containsAll(activeClassIds)) {
                throw new IllegalArgumentException("진행 중 반은 담당 반이어야 한다");
            }
        }

        @Override
        public String role() {
            return "teacher";
        }

        @Override
        public void requireClass(long classId) {
            if (!classIds.contains(classId)) {
                throw notFound();
            }
        }

        @Override
        public void requireCodeClass(long classId) {
            if (!activeClassIds.contains(classId)) {
                throw notFound();
            }
        }

        @Override
        public void requireStudent(long studentId) {
            if (!taughtStudent.test(studentId)) {
                throw new ApiException(CommonErrorCode.NOT_FOUND, "학생을 찾을 수 없어요");
            }
        }

        @Override
        public List<ClassDetail> filterClasses(List<ClassDetail> classes) {
            return classes.stream().filter(c -> classIds.contains(c.id())).toList();
        }

        @Override
        public Optional<Set<Long>> classIdsInScope() {
            return Optional.of(classIds);
        }

        @Override
        public Set<Long> withCreator(Set<Long> teacherIds) {
            Set<Long> withSelf = new TreeSet<>(teacherIds);
            withSelf.add(actorId);
            return sortedCopy(withSelf);
        }

        private static ApiException notFound() {
            return new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
        }
    }
}
