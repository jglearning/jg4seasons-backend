package com.jglearning.jg4seasons.admin.web;

import com.jglearning.jg4seasons.admin.StudentAdminService;
import com.jglearning.jg4seasons.admin.WithdrawnStudentService;
import com.jglearning.jg4seasons.admin.web.dto.PersonalCodeCardsResponse;
import com.jglearning.jg4seasons.admin.web.dto.PersonalCodesRegenerateRequest;
import com.jglearning.jg4seasons.admin.web.dto.PersonalCodesResponse;
import com.jglearning.jg4seasons.admin.web.dto.StudentCreateRequest;
import com.jglearning.jg4seasons.admin.web.dto.StudentCreatedResponse;
import com.jglearning.jg4seasons.admin.web.dto.StudentListResponse;
import com.jglearning.jg4seasons.admin.web.dto.StudentMoveRequest;
import com.jglearning.jg4seasons.admin.web.dto.StudentResponse;
import com.jglearning.jg4seasons.admin.web.dto.StudentSearchRequest;
import com.jglearning.jg4seasons.admin.web.dto.StudentSearchResponse;
import com.jglearning.jg4seasons.admin.web.dto.StudentUpdateRequest;
import com.jglearning.jg4seasons.admin.web.dto.WithdrawnStudentsResponse;
import com.jglearning.jg4seasons.infra.security.Principals;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 5.2 학생 관리(A-02). 관리자는 학원 전체, 교사는 담당 반 안에서(ADR 0056) — 범위 밖 반·학생은 404. 학원은 access 쿠키에서만. 범위는 DB의 지금
 * 역할(요청한 사람이 비활성이면 401). 개인 코드 평문이 나가는 반 경로(등록·카드·여러 명 재발급)는 교사에게 진행 중 담당 반만
 */
@RestController
@RequestMapping("/api/v1/admin")
@RolesAllowed("ADMIN")
public class StudentAdminController {

    private final StudentAdminService service;
    private final WithdrawnStudentService withdrawn;

    StudentAdminController(StudentAdminService service, WithdrawnStudentService withdrawn) {
        this.service = service;
        this.withdrawn = withdrawn;
    }

    @Operation(
            summary = "반 학생 목록",
            description = "현재 소속 학생(이름 순, 같으면 id 순). 개인 코드 평문 없음. 다른 학원 반은 404, 교사는 담당 아닌 반도 404(끝난 담당 반은 200)")
    @GetMapping("/classes/{id}/students")
    @RolesAllowed("TEACHER")
    public StudentListResponse listClassStudents(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return service.list(Principals.academyId(jwt), Principals.userId(jwt), id);
    }

    @Operation(
            summary = "학생 등록",
            description = "1~50명, 응답은 요청 순서. 학생마다 개인 코드(숫자 4자리, 학원 안 고유)를 발급해 평문을 준다(카드 인쇄용, 다시 보기는 카드"
                    + " 보기). 이름·학교·학년은 앞뒤 공백을 지운다(학교·학년이 비면 null), 같은 이름 허용. 다른 학원 반은 404, 진행 중(active)이"
                    + " 아닌 반은 409 CLASS_NOT_ACTIVE — 둘 다 아무도 만들지 않는다. 학생마다 personalCode를 지정할 수 있다(숫자 4자리, 없거나"
                    + " 빈 문자열이면 무작위): 같은 요청 안 중복은 400(errors[].field = students[i].personalCode), 학원에서 이미 쓰는"
                    + " 번호(퇴원생 포함)는 409 PERSONAL_CODE_TAKEN + 확장 필드 indexes(겹친 학생 항목 번호, 0부터) — 아무도 만들지 않는다."
                    + " 오류 순서: 404 → 400 중복 → 409 PERSONAL_CODE_TAKEN → 반 상태·사용권 오류(번호를 고쳐 다시 보내면 반 상태 오류가 날 수 있음)."
                    + " 교사는 진행 중 담당 반이 아니면 404(404가 먼저라 담당 아닌 반에서는 번호가 쓰이는지 알 수 없음). X-CSRF 필요")
    @PostMapping("/classes/{id}/students")
    @RolesAllowed("TEACHER")
    @ResponseStatus(HttpStatus.CREATED)
    public StudentCreatedResponse createClassStudents(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody StudentCreateRequest request) {
        return service.create(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "반 개인 코드 카드 보기",
            description =
                    "카드 다시 인쇄용. 그 반 지금 소속 학생(퇴원·이동한 학생 빠짐), 이름 순(같으면 id 순). 지금 개인 코드 평문을 다시 보여 준다 — 재발급하지"
                            + " 않으므로 로그인은 그대로. personalCode가 null이면 그 학생은 다시 볼 수 없다(카드에서 빼고 한 명 재발급). 다른 학원 반 404,"
                            + " 반 상태 무관(교사는 진행 중 담당 반만, 그 밖 404 — 교사 카드 경로와 같음). 조회마다 감사 로그(번호 없음). 응답은 캐시하지 않는다(Cache-Control no-store)")
    @GetMapping("/classes/{id}/students/personal-codes")
    @RolesAllowed("TEACHER")
    public ResponseEntity<PersonalCodeCardsResponse> listClassPersonalCodes(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        // 개인 코드 평문 응답이라 보안 기본 헤더에 기대지 않고 여기서 캐시 금지(#160, ADR 0054)
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.personalCodes(Principals.academyId(jwt), Principals.userId(jwt), id));
    }

    @Operation(
            summary = "개인 코드 여러 명 재발급",
            description = "명단·카드가 새어 나갔을 때 반 단위로 옛 코드를 무효로 하는 용도(두고 온 카드 다시 인쇄는 카드 보기). 그 반 현재 소속 학생만 —"
                    + " 하나라도 아니면 404이고 아무도 바꾸지 않는다. 같은 id는 한 번(첫 순서), 응답은 요청 순서."
                    + " 옛 코드는 바로 못 쓰고 그 학생들의 로그인 유지(refresh)가 모두 끊긴다. 학생마다 감사 로그. 교사는 진행 중 담당 반만(그 밖 404). X-CSRF 필요")
    @PostMapping("/classes/{id}/students/personal-codes/regenerate")
    @RolesAllowed("TEACHER")
    public PersonalCodesResponse regeneratePersonalCodes(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long id,
            @Valid @RequestBody PersonalCodesRegenerateRequest request) {
        return service.regenerate(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "학생 변경",
            description = "빠진 칸은 그대로, 이름은 앞뒤 공백을 지움, 학교·학년은 빈 문자열이면 지움. 바꿀 값이 없으면 400."
                    + " status inactive = 퇴원: 로그인 불가·로그인 유지(refresh) 끊김·반 소속 모두 끝남(기록 보존, 코드는 그대로), 퇴원 시각(초 단위)과"
                    + " 퇴원시킨 사람 저장(퇴원생 목록에 표시), 감사 로그. 이미 퇴원이면 아무것도 바뀌거나 늘지 않음(처음 퇴원 시각·사람 유지)."
                    + " active = 되살리기: 상태와 퇴원 시각·퇴원시킨 사람 비움, 감사 로그(반은 이동으로). 이미 활성이면 아무것도 늘지 않음."
                    + " 다른 학원 학생은 404. 교사는 지금 소속 반 중 담당 반이 있는 학생만(그 밖 404) — 퇴원생은"
                    + " 소속이 없어 교사가 되살릴 수 없다(관리자만). X-CSRF 필요")
    @PatchMapping("/students/{id}")
    @RolesAllowed("TEACHER")
    public StudentResponse updateStudent(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody StudentUpdateRequest request) {
        if (!request.hasChange()) {
            throw ApiException.validation("body", "바꿀 값이 없어요");
        }
        return service.update(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "퇴원생 목록",
            description = "그 학원 퇴원 학생(ADR 0057). 퇴원 최근 순, 같은 시각은 id 역순, 퇴원 시각을 모르는 학생(감사 기록 없던 옛 퇴원생)은 맨 뒤."
                    + " withdrawnBy는 퇴원시킨 사람의 지금 이름, 모르면 null. 되살린 학생은 빠진다. 관리자만(교사 403)."
                    + " page 0~100000, size 1~100(기본 50), 밖이면 400 VALIDATION")
    @GetMapping("/students/withdrawn")
    public WithdrawnStudentsResponse listWithdrawn(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "쪽 번호(0부터) 0~100000") @RequestParam(defaultValue = "0") @Min(0) @Max(100000)
                    int page,
            @Parameter(description = "쪽 크기 1~100") @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return withdrawn.list(Principals.academyId(jwt), Principals.userId(jwt), page, size);
    }

    @Operation(
            summary = "학생 반 이동",
            description = "지금 반(여럿이면 모두)에서 나가고 새 반 하나에 들어간다. 기록은 남는다. 감사 로그. 다른 학원 학생·반은 404."
                    + " 퇴원생 409 STUDENT_INACTIVE, 진행 중이 아닌 반 409 CLASS_NOT_ACTIVE, 이미 그 반에만 있으면 409 ALREADY_IN_CLASS."
                    + " 교사는 담당 반 학생만(그 밖 404, 409보다 먼저), 받는 반은 학원 안 아무 반(반 고르기 목록). X-CSRF 필요")
    @PostMapping("/students/{id}/move")
    @RolesAllowed("TEACHER")
    public StudentResponse move(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody StudentMoveRequest request) {
        return service.move(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "학생 이름으로 찾기",
            description = "학원 전체(퇴원 포함), 이름 부분 일치(앞뒤 공백 무시, %·_는 글자 그대로), 이름 순, 최대 50명. class는 지금 반(여럿이면 id가"
                    + " 가장 작은 반), 없으면 null. 교사는 담당 반에 지금 소속된 학생만(퇴원생 없음, 담당 반이 없으면 빈 목록). 이름은 본문으로만. X-CSRF 필요")
    @PostMapping("/students/search")
    @RolesAllowed("TEACHER")
    public StudentSearchResponse search(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StudentSearchRequest request) {
        return service.search(Principals.academyId(jwt), Principals.userId(jwt), request);
    }
}
