package com.jglearning.jg4seasons.admin;

import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.auth.api.StaffRole;
import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.ClassRoster;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.clazz.api.ClassTeachers;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 관리 범위 만들기(ADR 0056). 쓰기 메서드는 학원 잠금(academy.api.AcademyDirectory.lockForAdminWrite) 뒤에 부른다 — 잠금 전에 만든 범위는 그사이 담당
 * 교사가 바뀌면 낡은 값이 된다. 역할은 JWT가 아닌 DB의 지금 역할(활성 교사·관리자가 아니면 401)
 */
@Component
public class ManageScopes {

    private final StaffAccounts staff;
    private final ClassTeachers classTeachers;
    private final ClassManagement classes;
    private final ClassRoster roster;

    public ManageScopes(StaffAccounts staff, ClassTeachers classTeachers, ClassManagement classes, ClassRoster roster) {
        this.staff = staff;
        this.classTeachers = classTeachers;
        this.classes = classes;
        this.roster = roster;
    }

    public ManageScope of(long academyId, long actorId) {
        if (staff.requireActiveStaff(academyId, actorId) == StaffRole.ADMIN) {
            return new ManageScope.WholeAcademy(academyId, actorId);
        }
        Set<Long> own = Set.copyOf(classTeachers.classIdsOf(academyId, actorId));
        Set<Long> active = classes.list(academyId, Optional.of(ClassStatus.ACTIVE)).stream()
                .map(ClassDetail::id)
                .filter(own::contains)
                .collect(Collectors.toUnmodifiableSet());
        return new ManageScope.OwnClasses(
                academyId, actorId, own, active, studentId -> roster.isTaughtBy(academyId, studentId, actorId));
    }
}
