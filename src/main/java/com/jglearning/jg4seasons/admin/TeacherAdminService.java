package com.jglearning.jg4seasons.admin;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.admin.web.dto.TeacherCreateRequest;
import com.jglearning.jg4seasons.admin.web.dto.TeacherListResponse;
import com.jglearning.jg4seasons.admin.web.dto.TeacherOptionsResponse;
import com.jglearning.jg4seasons.admin.web.dto.TeacherOptionsResponse.TeacherOption;
import com.jglearning.jg4seasons.admin.web.dto.TeacherResponse;
import com.jglearning.jg4seasons.admin.web.dto.TeacherUpdateRequest;
import com.jglearning.jg4seasons.auth.api.AccountStatus;
import com.jglearning.jg4seasons.auth.api.NewStaff;
import com.jglearning.jg4seasons.auth.api.StaffAccount;
import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.auth.api.StaffChange;
import com.jglearning.jg4seasons.auth.api.StaffRole;
import com.jglearning.jg4seasons.clazz.api.ClassTeachers;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5.3 관리자 교사 API(ADM-04). 계정은 auth, 담당 반은 clazz — 한 트랜잭션에서 조립한다(반 배정이 404면 계정도 만들지 않음). academyId·actorId는
 * 컨트롤러가 인증 주체(JWT)에서 넘긴다. 모든 메서드는 먼저 요청한 사람이 지금도 활성 관리자인지 확인한다(JWT role만 믿지 않음). 쓰기는 그보다 먼저 학원 잠금
 * (AcademyDirectory.lockForAdminWrite)으로 같은 학원 관리 쓰기를 줄 세운다(반 관리 API와 담당 교사 교착 방지).
 */
@Service
@Transactional
public class TeacherAdminService {

    private final AcademyDirectory academies;
    private final StaffAccounts accounts;
    private final ClassTeachers classTeachers;

    TeacherAdminService(AcademyDirectory academies, StaffAccounts accounts, ClassTeachers classTeachers) {
        this.academies = academies;
        this.accounts = accounts;
        this.classTeachers = classTeachers;
    }

    @Transactional(readOnly = true)
    public TeacherListResponse list(long academyId, long actorId) {
        accounts.requireActiveAdmin(academyId, actorId);
        List<TeacherResponse> items = accounts.list(academyId).stream()
                .map(account -> toResponse(academyId, account))
                .toList();
        return new TeacherListResponse(items, items.size());
    }

    /** 담당 교사 고르기: 학원의 활성 교사·관리자, id 순. 교사도 본다(ADR 0056). 활성 교사·관리자만(아니면 401) */
    @Transactional(readOnly = true)
    public TeacherOptionsResponse options(long academyId, long actorId) {
        accounts.requireActiveStaff(academyId, actorId);
        return new TeacherOptionsResponse(accounts.list(academyId).stream()
                .filter(account -> account.status() == AccountStatus.ACTIVE)
                .map(account -> new TeacherOption(account.id(), account.name()))
                .toList());
    }

    public TeacherResponse create(long academyId, long actorId, TeacherCreateRequest request) {
        academies.lockForAdminWrite(academyId);
        accounts.requireActiveAdmin(academyId, actorId);
        StaffAccount created = accounts.create(
                academyId,
                new NewStaff(
                        request.name(), request.loginId(), request.password(), StaffRole.fromValue(request.role())));
        classTeachers.replace(academyId, created.id(), new HashSet<>(request.classIds()), AuditActor.admin(actorId));
        return toResponse(academyId, created);
    }

    public TeacherResponse update(long academyId, long actorId, long teacherId, TeacherUpdateRequest request) {
        academies.lockForAdminWrite(academyId);
        accounts.requireActiveAdmin(academyId, actorId);
        StaffAccount changed = accounts.change(
                academyId,
                actorId,
                teacherId,
                new StaffChange(
                        Optional.ofNullable(request.name()),
                        Optional.ofNullable(request.status()).map(AccountStatus::fromValue),
                        Optional.ofNullable(request.password())));
        if (request.classIds() != null) {
            // 관리자 전용 경로(requireActiveAdmin을 거침). 바뀐 반마다 감사 CLASS_TEACHERS_CHANGE
            classTeachers.replace(academyId, teacherId, new HashSet<>(request.classIds()), AuditActor.admin(actorId));
        }
        return toResponse(academyId, changed);
    }

    private TeacherResponse toResponse(long academyId, StaffAccount account) {
        return new TeacherResponse(
                account.id(),
                account.name(),
                account.loginId(),
                account.role().value(),
                account.status().value(),
                classTeachers.classIdsOf(academyId, account.id()),
                account.lastLoginAt());
    }
}
