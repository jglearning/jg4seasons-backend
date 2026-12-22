package com.jglearning.jg4seasons.teacher.web;

import com.jglearning.jg4seasons.infra.security.Principals;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.teacher.TeacherDetailService;
import com.jglearning.jg4seasons.teacher.TeacherScheduleService;
import com.jglearning.jg4seasons.teacher.TeacherStudentService;
import com.jglearning.jg4seasons.teacher.web.dto.PersonalCodeRegenerateRequest;
import com.jglearning.jg4seasons.teacher.web.dto.PersonalCodeResponse;
import com.jglearning.jg4seasons.teacher.web.dto.SessionCancelRequest;
import com.jglearning.jg4seasons.teacher.web.dto.SessionListResponse;
import com.jglearning.jg4seasons.teacher.web.dto.SessionUpdateRequest;
import com.jglearning.jg4seasons.teacher.web.dto.StudentDetailResponse;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherLessonDetailResponse;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherPersonalCodeCardsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 4.3~4.8 교사 학생·회차 상세(T-04·T-05), 진도표(T-06), 개인 코드 재발급. 교사(관리자 포함), 담당 반·그 반 학생만 — 그 밖은 404. 모두 구현(4.3·4.4 이슈 #39, 4.5~4.7 이슈 #41 — ADR 0030, 4.8 이슈 #29).
 */
@RestController
@RolesAllowed("TEACHER")
public class TeacherDetailController {

    private final TeacherStudentService students;
    private final TeacherDetailService details;
    private final TeacherScheduleService schedules;

    TeacherDetailController(
            TeacherStudentService students, TeacherDetailService details, TeacherScheduleService schedules) {
        this.students = students;
        this.details = details;
        this.schedules = schedules;
    }

    @Operation(
            summary = "학생 상세",
            description = "그 반에서 열린 회차(seq 순)별 지문 트랙(지문 → 목소리 순, 안 들은 트랙 포함)·회차 진도·단어 학습."
                    + " 회차 진도가 없으면 not_started·0/지문 수(매트릭스와 같음). 학생은 그 반 현재 소속만 — 그 밖(다른 반·퇴원·다른 학원)은 404."
                    + " 요청한 교사가 비활성화됐으면 401")
    @GetMapping("/api/v1/teacher/classes/{classId}/students/{studentId}")
    public StudentDetailResponse student(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @PathVariable @Positive long studentId) {
        return details.student(Principals.academyId(jwt), Principals.userId(jwt), classId, studentId);
    }

    @Operation(
            summary = "회차 상세",
            description = "학생 × 지문 트랙 표(트랙은 지문 → 목소리 순, 학생은 그 반 현재 소속 이름 순 — 매트릭스와 같은 학생)."
                    + " byTrack은 들은 트랙만. 수업 전 회차도 조회된다. 그 반 권의 회차가 아니거나, 없거나, 그 반 진도표에 없으면(시작 회차 앞 회차) 404."
                    + " 요청한 교사가 비활성화됐으면 401")
    @GetMapping("/api/v1/teacher/classes/{classId}/lessons/{lessonCode}")
    public TeacherLessonDetailResponse lesson(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @Parameter(description = "회차 코드", example = "L2-B1-05")
                    @PathVariable
                    @Pattern(regexp = "^[A-Za-z0-9-]{1,10}$", message = "회차 코드 형식이 아니에요")
                    String lessonCode) {
        return details.lesson(Principals.academyId(jwt), Principals.userId(jwt), classId, lessonCode);
    }

    @Operation(
            summary = "진도표",
            description = "휴강 행 포함, seq 순(= 날짜 순, 같은 날은 휴강 행 먼저). 휴강하면 행이 남고 같은 회차가 새 행으로 들어가 행 수가 회차 수보다 많을 수 있다."
                    + " 요청한 교사가 비활성화됐으면 401, 담당 아닌 반은 404")
    @GetMapping("/api/v1/teacher/classes/{classId}/sessions")
    public SessionListResponse sessions(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long classId) {
        return schedules.sessions(Principals.academyId(jwt), Principals.userId(jwt), classId);
    }

    @Operation(
            summary = "진도표 한 행 수정",
            description =
                    "날짜·메모. 메모는 지난 수업·휴강 행도 언제든(\"\" = 지움). 날짜가 지금과 같으면 날짜 변경이 아니다(메모만 반영, shiftFollowing 무시). 날짜는 반 시작일 이후, 앞 수업보다 뒤여야 하고, shiftFollowing이 아니면 뒤 수업보다 앞이어야 한다"
                            + "(아니면 400 scheduledDate). shiftFollowing이면 뒤 수업들을 새 날짜의 다음 수업일(수업 요일, 휴강 날짜 제외)부터 차례로 다시 놓는다."
                            + " 지난 수업도 바꿀 수 있다(과거 날짜로도 — 밀면 뒤 수업도 과거 날짜를 받을 수 있다). 휴강 행의 날짜 변경은 400. 바꿀 값이 없으면 400. 회차 순서 바꾸기는 1차에 없다."
                            + " 바뀐 뒤 진도표 전체(seq는 날짜 순으로 다시 매김 — 이 응답으로 다시 그린다). X-CSRF 필요")
    @PatchMapping("/api/v1/teacher/classes/{classId}/sessions/{seq}")
    public SessionListResponse updateSession(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @Parameter(description = "진도표 행 번호 1~99(방금 받은 진도표의 seq)") @PathVariable @Min(1) @Max(99) int seq,
            @Valid @RequestBody SessionUpdateRequest request) {
        if (!request.hasChange()) {
            throw ApiException.validation("body", "바꿀 값이 없어요");
        }
        return schedules.update(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                classId,
                seq,
                request.scheduledDate(),
                request.note(),
                Boolean.TRUE.equals(request.shiftFollowing()));
    }

    @Operation(
            summary = "휴강",
            description =
                    "그 행은 날짜 그대로 cancelled로 남는다(메모 저장). shiftFollowing이면 같은 회차가 새 행으로 들어가고 뒤 수업들이 한 칸씩 다음 수업일로 밀린다"
                            + "(행 +1). false면 그 행만 휴강(그 회차는 건너뜀). note \"\" = 메모 없음. 이미 휴강한 행이면 아무것도 바꾸지 않고 200(메모도 — 메모는 4.6으로). 지난 수업도 휴강할 수 있다."
                            + " 바뀐 뒤 진도표 전체(seq 다시 매김). X-CSRF 필요")
    @PostMapping("/api/v1/teacher/classes/{classId}/sessions/{seq}/cancel")
    public SessionListResponse cancelSession(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long classId,
            @Parameter(description = "진도표 행 번호 1~99(방금 받은 진도표의 seq)") @PathVariable @Min(1) @Max(99) int seq,
            @Valid @RequestBody SessionCancelRequest request) {
        return schedules.cancel(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                classId,
                seq,
                request.note(),
                request.shiftFollowing());
    }

    @Operation(
            summary = "반 개인 코드 카드 보기",
            description = "카드 다시 인쇄용. 교사는 진행 중 담당 반, 관리자는 학원 안 반(상태 무관) — 그 밖(다른 학원·담당 아님·끝난 반)은 404, 요청한 교사가"
                    + " 비활성화됐으면 401. 그 반 지금 소속 학생(퇴원·이동한 학생 빠짐), 이름 순(같으면 id 순). 지금 개인 코드 평문을 다시 보여 준다 —"
                    + " 재발급하지 않으므로 로그인은 그대로. personalCode가 null이면 그 학생은 다시 볼 수 없다(카드에서 빼고 한 명 재발급). 조회마다"
                    + " 감사 로그(번호 없음). 응답은 캐시하지 않는다(Cache-Control no-store)")
    @GetMapping("/api/v1/teacher/classes/{classId}/students/personal-codes")
    public ResponseEntity<TeacherPersonalCodeCardsResponse> listTeacherClassPersonalCodes(
            @AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long classId) {
        // 개인 코드 평문 응답이라 보안 기본 헤더에 기대지 않고 여기서 캐시 금지(#160, ADR 0054)
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(students.personalCodes(Principals.academyId(jwt), Principals.userId(jwt), classId));
    }

    @Operation(
            summary = "개인 코드 재발급",
            description = "교사는 담당 반에 지금 소속인 학생만, 관리자는 학원 안 어느 반이든 지금 소속인 학생 — 그 밖(다른 학원·담당 아님·퇴원·반 없음)은 404."
                    + " 새 코드(숫자 4자리, 0으로 시작 가능) 평문(다시 보기는 반 카드 보기). 옛 코드는 바로 무효, 그 학생의 refresh는 모두 끊긴다"
                    + "(남은 access는 최대 30분). 감사 로그. 요청한 교사가 비활성화됐으면 401. X-CSRF 필요. 본문(선택) personalCode로 새 번호를"
                    + " 정할 수 있다(숫자 4자리, 본문·칸이 없거나 빈 문자열이면 무작위): 학원에서 이미 쓰는 번호(그 학생의 지금 번호 포함)는 409"
                    + " PERSONAL_CODE_TAKEN, 아무것도 바뀌지 않는다. 담당 범위 404가 409보다 먼저. 감사 detail에 chosen: true(번호 없음)")
    @PostMapping("/api/v1/teacher/students/{studentId}/personal-code/regenerate")
    public PersonalCodeResponse regeneratePersonalCode(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long studentId,
            @RequestBody(required = false) @Valid @Nullable PersonalCodeRegenerateRequest request) {
        return students.regeneratePersonalCode(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                studentId,
                request == null ? null : request.personalCode());
    }
}
