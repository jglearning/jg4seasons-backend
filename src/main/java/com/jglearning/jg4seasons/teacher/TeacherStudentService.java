package com.jglearning.jg4seasons.teacher;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.PersonalCodeCard;
import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.auth.api.StaffRole;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import com.jglearning.jg4seasons.clazz.api.ClassRoster;
import com.jglearning.jg4seasons.infra.audit.AuditAction;
import com.jglearning.jg4seasons.infra.audit.AuditLogger;
import com.jglearning.jg4seasons.infra.audit.AuditTarget;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.teacher.web.dto.PersonalCodeResponse;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherPersonalCodeCardsResponse;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherPersonalCodeCardsResponse.TeacherPersonalCodeCardItem;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 4.8 교사의 학생 개인 코드 재발급(T-04). 교사는 담당 반에 지금 소속인 학생만, 관리자는 학원 안 어느 반이든 지금 소속인 학생(결정 K) — 그 밖(다른 학원·
 * 담당 아님·퇴원·반 없음·학생 아님)은 404. academyId·actorId는 컨트롤러가 인증 주체(JWT)에서 넘긴다. 학원 잠금 → 활성 교사·관리자 확인 순서는 관리자
 * API와 같다(같은 학원 코드 발급을 줄 세움). 평문은 응답에만, 감사 detail·로그에 남기지 않는다.
 */
@Service
@Transactional
public class TeacherStudentService {

    private final AcademyDirectory academies;
    private final StaffAccounts staff;
    private final StudentAccounts students;
    private final ClassRoster roster;
    private final AuditLogger auditLogger;
    private final TeacherScope scope;

    TeacherStudentService(
            AcademyDirectory academies,
            StaffAccounts staff,
            StudentAccounts students,
            ClassRoster roster,
            AuditLogger auditLogger,
            TeacherScope scope) {
        this.academies = academies;
        this.staff = staff;
        this.students = students;
        this.roster = roster;
        this.auditLogger = auditLogger;
        this.scope = scope;
    }

    /**
     * 반 카드 다시 보기(ADR 0054). 교사는 진행 중 담당 반, 관리자는 학원 안 반(상태 무관) — 그 밖 404(TeacherScope.activeClassOf, 비활성 교사 401). 그
     * 반 지금 소속 학생만, 이름 순. 조회 1회에 감사 1건(대상 반, detail에 학생 수·via·role — 번호 없음). 감사 INSERT 때문에 쓰기 트랜잭션
     */
    public TeacherPersonalCodeCardsResponse personalCodes(long academyId, long actorId, long classId) {
        TeacherScope.ScopedClass scoped = scope.activeClassOf(academyId, actorId, classId);
        long scopedClassId = scoped.clazz().classId();
        List<PersonalCodeCard> cards =
                students.personalCodes(academyId, roster.currentStudentIds(academyId, scopedClassId));
        auditLogger.record(
                academyId,
                actorId,
                AuditAction.PERSONAL_CODE_VIEW,
                AuditTarget.CLASS,
                scopedClassId,
                Map.of(
                        "count",
                        cards.size(),
                        "via",
                        "teacher",
                        "role",
                        scoped.role().value()));
        return new TeacherPersonalCodeCardsResponse(cards.stream()
                .map(c -> new TeacherPersonalCodeCardItem(c.studentId(), c.name(), c.personalCode()))
                .toList());
    }

    /**
     * chosenCode: 지정한 새 번호(ADR 0050), null이면 무작위. 범위 확인(404)을 번호 확인(409)보다 먼저 한다 — 담당 아닌 학생에게 번호를 넣어 보며 그 번호를
     * 쓰는지 알아낼 수 없게. 감사 detail에는 지정 여부(chosen)만
     */
    public PersonalCodeResponse regeneratePersonalCode(
            long academyId, long actorId, long studentId, @Nullable String chosenCode) {
        academies.lockForAdminWrite(academyId);
        StaffRole role = staff.requireActiveStaff(academyId, actorId);
        boolean allowed = switch (role) {
            case TEACHER -> roster.isTaughtBy(academyId, studentId, actorId);
            case ADMIN -> roster.isCurrentMemberOfAny(academyId, studentId);
        };
        if (!allowed) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "담당 반 학생이 아니에요");
        }
        IssuedCode issued = chosenCode == null
                ? students.regenerate(academyId, List.of(studentId)).get(0)
                : students.regenerateAs(academyId, studentId, chosenCode);
        auditLogger.record(
                academyId,
                actorId,
                AuditAction.PERSONAL_CODE_REGENERATE,
                AuditTarget.STUDENT,
                studentId,
                chosenCode == null
                        ? Map.of("via", "teacher", "role", role.value())
                        : Map.of("via", "teacher", "role", role.value(), "chosen", true));
        return new PersonalCodeResponse(issued.studentId(), issued.name(), issued.personalCode());
    }
}
