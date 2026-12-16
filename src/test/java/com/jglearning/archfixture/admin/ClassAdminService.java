package com.jglearning.archfixture.admin;

import com.jglearning.archfixture.academy.api.AcademyDirectory;
import com.jglearning.archfixture.admin.web.dto.ClassCreateRequest;
import com.jglearning.archfixture.auth.api.StaffAccounts;

/** 관리 범위 규칙 예제: 정상 넷(create·options는 확인 없이 열림, find, 잠금 뒤 계산) + 위반 다섯. */
public class ClassAdminService {
    private final ManageScopes scopes;
    private final StaffAccounts staff;
    private final AcademyDirectory academies;

    public ClassAdminService(ManageScopes scopes, StaffAccounts staff, AcademyDirectory academies) {
        this.scopes = scopes;
        this.staff = staff;
        this.academies = academies;
    }

    /** 정상: 새 반이라 확인할 반이 없음(규칙의 unchecked 시그니처) */
    public void create(long academyId, long actorId, ClassCreateRequest request) {
        academies.lockForAdminWrite(academyId);
        scopes.of(academyId, actorId);
    }

    /** 위반 1건: 이름은 create지만 unchecked 시그니처가 아니라 면제되지 않는다 */
    public void create(long academyId, long actorId) {
        scopes.of(academyId, actorId);
    }

    /** 정상: 학원 전체 고르기 목록(unchecked) */
    public void options(long academyId, long actorId) {
        scopes.of(academyId, actorId);
    }

    /** 정상: 계산하고 확인 */
    public void find(long academyId, long actorId, long classId) {
        scopes.of(academyId, actorId).requireClass(classId);
    }

    /** 정상: 학원 잠금 뒤 계산하고 확인 */
    public void update(long academyId, long actorId, long classId) {
        academies.lockForAdminWrite(academyId);
        scopes.of(academyId, actorId).requireClass(classId);
    }

    /** 위반 1건: 학원 잠금 전에 범위를 계산한다 */
    public void scopeBeforeLock(long academyId, long actorId, long classId) {
        ManageScope scope = scopes.of(academyId, actorId);
        academies.lockForAdminWrite(academyId);
        scope.requireClass(classId);
    }

    /** 위반 1건: 관리자 확인을 부른다(계산·확인은 함) */
    public void adminCheck(long academyId, long actorId, long classId) {
        staff.requireActiveAdmin(academyId, actorId);
        scopes.of(academyId, actorId).requireClass(classId);
    }

    /** 위반 2건: 계산도 확인도 없다 */
    public void noScope(long academyId, long classId) {}

    /** 위반 1건: 계산만 하고 거르지 않는다 */
    public void computedOnly(long academyId, long actorId, long classId) {
        scopes.of(academyId, actorId);
    }

    private void helperWithoutScope() {}
}
