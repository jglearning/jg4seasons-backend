package com.jglearning.jg4seasons.admin;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.admin.web.dto.ClassOrderRequest;
import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5.1 반 목록 순서 변경(ADM-07, ADR 0061). 관리자 전용 — 학원 전체가 같이 보는 순서라 교사에게 연 반 관리(ClassAdminService, 관리 범위)와 따로 둔다. 학원 잠금
 * (AcademyDirectory.lockForAdminWrite)이 첫 문장이라 반 생성(맨 뒤 자리 계산)·다른 순서 저장과 줄을 선다. academyId·actorId는 컨트롤러가 인증 주체(JWT)
 * 에서 넘긴다
 */
@Service
@Transactional
public class ClassOrderService {

    private final AcademyDirectory academies;
    private final StaffAccounts accounts;
    private final ClassManagement classes;

    ClassOrderService(AcademyDirectory academies, StaffAccounts accounts, ClassManagement classes) {
        this.academies = academies;
        this.accounts = accounts;
        this.classes = classes;
    }

    /** 활성 관리자가 아니면 401(남은 access 대비). 규칙(빠진 반은 뒤에)·400·404는 clazz가 한다. 감사 기록 없음 */
    public void reorder(long academyId, long actorId, ClassOrderRequest request) {
        academies.lockForAdminWrite(academyId);
        accounts.requireActiveAdmin(academyId, actorId);
        classes.reorder(academyId, request.classIds());
    }
}
