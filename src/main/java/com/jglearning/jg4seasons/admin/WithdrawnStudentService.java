package com.jglearning.jg4seasons.admin;

import com.jglearning.jg4seasons.admin.web.dto.WithdrawnStudentsResponse;
import com.jglearning.jg4seasons.admin.web.dto.WithdrawnStudentsResponse.WithdrawnStudentActor;
import com.jglearning.jg4seasons.admin.web.dto.WithdrawnStudentsResponse.WithdrawnStudentItem;
import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import com.jglearning.jg4seasons.auth.api.WithdrawnPage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 5.2 퇴원생 목록(ADR 0057). 관리자만 — 요청한 사람이 지금 활성 관리자인지 DB로 확인(비활성이면 401) */
@Service
@Transactional(readOnly = true)
public class WithdrawnStudentService {

    private final StaffAccounts staff;
    private final StudentAccounts students;

    WithdrawnStudentService(StaffAccounts staff, StudentAccounts students) {
        this.staff = staff;
        this.students = students;
    }

    public WithdrawnStudentsResponse list(long academyId, long actorId, int page, int size) {
        staff.requireActiveAdmin(academyId, actorId);
        WithdrawnPage result = students.withdrawn(academyId, page, size);
        return new WithdrawnStudentsResponse(
                result.total(),
                result.items().stream()
                        .map(s -> new WithdrawnStudentItem(
                                s.id(),
                                s.name(),
                                s.school().orElse(null),
                                s.grade().orElse(null),
                                s.withdrawnAt().orElse(null),
                                s.withdrawnBy()
                                        .map(a -> new WithdrawnStudentActor(a.id(), a.name()))
                                        .orElse(null)))
                        .toList());
    }
}
