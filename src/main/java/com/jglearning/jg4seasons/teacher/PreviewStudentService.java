package com.jglearning.jg4seasons.teacher;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.teacher.TeacherScope.ScopedClass;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교사·관리자 × 반 미리보기 학생(ADR 0047, TCH-10). 범위: 교사는 진행 중 담당 반, 관리자는 학원 안 진행 중 반 — 그 밖은 404. 순서: 범위 확인 → 반 행 잠금 →
 * 소속 잠금 읽기 → 만들기·바꾸기. 들어가기(쿠키 발급)는 #113
 */
@Service
@Transactional
public class PreviewStudentService {

    private final TeacherScope scope;
    private final ClassPreviews previews;
    private final PreviewAccounts accounts;

    PreviewStudentService(TeacherScope scope, ClassPreviews previews, PreviewAccounts accounts) {
        this.scope = scope;
        this.previews = previews;
        this.accounts = accounts;
    }

    /** 그 사람의 그 반 미리보기 학생 id. 없으면 만든다 */
    public long ensure(long academyId, long actorId, long classId) {
        long scopedClassId = lockedClass(academyId, actorId, classId);
        Optional<Long> existing = previews.studentOf(academyId, scopedClassId, actorId);
        if (existing.isPresent()) {
            return existing.get();
        }
        long created = accounts.create(academyId);
        previews.attach(academyId, scopedClassId, actorId, created);
        return created;
    }

    /** 처음부터 다시: 새 미리보기 학생으로 바꾸고 옛 학생은 비활성 + refresh 끊기(원본 기록은 그대로 — ADR-06). 없으면 ensure와 같다 */
    public long reset(long academyId, long actorId, long classId) {
        long scopedClassId = lockedClass(academyId, actorId, classId);
        if (previews.studentOf(academyId, scopedClassId, actorId).isEmpty()) {
            long created = accounts.create(academyId);
            previews.attach(academyId, scopedClassId, actorId, created);
            return created;
        }
        long created = accounts.create(academyId);
        long old = previews.replace(academyId, scopedClassId, actorId, created);
        accounts.retire(academyId, old);
        return created;
    }

    /** 범위 확인(진행 중 반만, 관리자 포함) 뒤 반 행 잠금 */
    private long lockedClass(long academyId, long actorId, long classId) {
        ScopedClass scoped = scope.activeClassOf(academyId, actorId, classId);
        // activeClassOf는 관리자를 반 상태와 무관하게 통과시킨다. 미리보기 학생은 진행 중 반만 보이므로(currentClasses) 관리자도 막는다
        if (scoped.clazz().status() != ClassStatus.ACTIVE) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
        }
        long scopedClassId = scoped.clazz().classId();
        previews.lockClass(academyId, scopedClassId); // 범위 확인을 거친 id로만 잠그고 쓴다
        return scopedClassId;
    }
}
