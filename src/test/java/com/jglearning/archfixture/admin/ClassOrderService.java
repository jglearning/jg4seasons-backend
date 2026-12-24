package com.jglearning.archfixture.admin;

import com.jglearning.archfixture.academy.api.AcademyDirectory;
import com.jglearning.archfixture.auth.api.StaffAccounts;
import com.jglearning.archfixture.clazz.api.ClassManagement;
import java.util.List;

/** 정상: 학원 잠금 → 활성 관리자 확인 → 순서 저장. 순서 저장을 부를 수 있는 유일한 곳 */
public class ClassOrderService {
    private final AcademyDirectory academies;
    private final StaffAccounts staff;
    private final ClassManagement classes;

    public ClassOrderService(AcademyDirectory academies, StaffAccounts staff, ClassManagement classes) {
        this.academies = academies;
        this.staff = staff;
        this.classes = classes;
    }

    public void reorder(long academyId, long actorId, List<Long> classIds) {
        academies.lockForAdminWrite(academyId);
        staff.requireActiveAdmin(academyId, actorId);
        classes.reorder(academyId, classIds);
    }
}
