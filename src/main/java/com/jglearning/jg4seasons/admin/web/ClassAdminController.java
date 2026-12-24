package com.jglearning.jg4seasons.admin.web;

import com.jglearning.jg4seasons.admin.ClassAdminService;
import com.jglearning.jg4seasons.admin.ClassOrderService;
import com.jglearning.jg4seasons.admin.web.dto.AccessCodeResponse;
import com.jglearning.jg4seasons.admin.web.dto.ClassCreateRequest;
import com.jglearning.jg4seasons.admin.web.dto.ClassListResponse;
import com.jglearning.jg4seasons.admin.web.dto.ClassOptionsResponse;
import com.jglearning.jg4seasons.admin.web.dto.ClassOrderRequest;
import com.jglearning.jg4seasons.admin.web.dto.ClassResponse;
import com.jglearning.jg4seasons.admin.web.dto.ClassUpdateRequest;
import com.jglearning.jg4seasons.admin.web.dto.ClassWeekdaysRequest;
import com.jglearning.jg4seasons.infra.security.Principals;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 5.1 반 관리(A-01). 관리자만. 학원은 access 쿠키(JWT aca)에서만 — 다른 학원 반·교사 id는 404. 요청한 관리자가 비활성화됐거나 역할이 바뀌었거나 학원이
 * 정지됐으면(남은 access) 401.
 */
@RestController
@RequestMapping("/api/v1/admin/classes")
@RolesAllowed("ADMIN")
public class ClassAdminController {

    private final ClassAdminService service;
    private final ClassOrderService orderService;

    ClassAdminController(ClassAdminService service, ClassOrderService orderService) {
        this.service = service;
        this.orderService = orderService;
    }

    @Operation(
            summary = "반 목록",
            description = "관리자가 정한 순서(순서 변경으로 저장한 순서, 새 반은 맨 뒤), 가입 코드 포함. status를 빼면 전부. 교사는 담당 반만(반 상태 무관)")
    @GetMapping
    @RolesAllowed("TEACHER")
    public ClassListResponse listClasses(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "active · finished · archived")
                    @RequestParam(required = false)
                    @Pattern(regexp = "^(active|finished|archived)$", message = "상태는 active·finished·archived예요")
                    String status) {
        return service.list(Principals.academyId(jwt), Principals.userId(jwt), Optional.ofNullable(status));
    }

    @Operation(
            summary = "반 생성",
            description = "진도표(시작 회차부터 권의 끝 회차까지 — 시작 회차 1이면 블랙 28, 그 밖 24회. 개강일 포함, 수업 요일마다, 공휴일 미반영)와"
                    + " 가입 코드를 함께 만든다. 없는 권·잘못된 요일·이름·시작 회차는 400(errors[].field), 다른 학원·비활성 교사는 404. 교사가 만들면 담당 교사에 자기가 들어간다"
                    + "(teacherIds에 없어도). X-CSRF 필요")
    @PostMapping
    @RolesAllowed("TEACHER")
    @ResponseStatus(HttpStatus.CREATED)
    public ClassResponse createClass(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ClassCreateRequest request) {
        return service.create(Principals.academyId(jwt), Principals.userId(jwt), request);
    }

    @Operation(
            summary = "반 고르기",
            description = "학원의 진행 중 반 전부(관리자가 정한 순서). 교사에게도 담당과 무관하게 학원 전체 — 학생 이동 대상 고르기용. 학생·가입 코드 칸 없음")
    @GetMapping("/options")
    @RolesAllowed("TEACHER")
    public ClassOptionsResponse classOptions(@AuthenticationPrincipal Jwt jwt) {
        return service.options(Principals.academyId(jwt), Principals.userId(jwt));
    }

    @Operation(
            summary = "반 순서 변경",
            description = "학원 반 목록의 순서를 저장한다. classIds 순서대로 1번부터 매기고, classIds에 없는 반(끝난 반·보관 반 포함)은 그 뒤에 지금 순서대로 이어진다."
                    + " 관리자 반 목록·반 고르기·교사 반 목록·교사 계정의 classIds·현황이 이 순서로 나온다. 새로 만든 반은 맨 뒤. 204, 본문 없음."
                    + " 400 VALIDATION(classIds가 없거나 비었거나 1000개 초과, 같은 id 두 번, 항목이 null이거나 숫자가 아님), 그 학원 반이 아닌 id가 하나라도 있으면"
                    + " 404 — 모두 아무것도 바꾸지 않음. 관리자만(교사 403). X-CSRF 필요")
    @PutMapping("/order")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reorderClasses(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ClassOrderRequest request) {
        orderService.reorder(Principals.academyId(jwt), Principals.userId(jwt), request);
    }

    @Operation(summary = "반 상세", description = "다른 학원 반은 404. 교사는 담당 아닌 반도 404")
    @GetMapping("/{id}")
    @RolesAllowed("TEACHER")
    public ClassResponse find(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return service.find(Principals.academyId(jwt), Principals.userId(jwt), id);
    }

    @Operation(
            summary = "반 변경",
            description = "빠진 칸은 그대로. 권·개강일·시작 회차는 바꿀 수 없음(새 반으로), 요일은 수업 요일 변경으로. active가 아니면 그 반 가입 코드로 입장할 수 없음."
                    + " teacherIds는 전체 교체. 다른 학원 반·교사는 404, 교사는 담당 아닌 반도 404. 교사가 자기를 빼면 그 뒤 그 반은 404. X-CSRF 필요")
    @PatchMapping("/{id}")
    @RolesAllowed("TEACHER")
    public ClassResponse updateClass(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody ClassUpdateRequest request) {
        return service.update(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "수업 요일 변경",
            description = "요일을 바꾸고, 수업일이 fromDate 이후(그날 포함)인 수업 행을 진도표 순서대로 새 요일에 다시 놓는다(첫 행 = fromDate부터 가장 이른 새 요일)."
                    + " fromDate 전 행과 휴강 행은 그대로이고 휴강 날짜는 건너뜀, seq는 날짜 순으로 다시 매김. 같은 요일을 보내도 같은 규칙으로 다시 놓는다(행마다 옮긴 날짜는"
                    + " 요일대로 돌아감). 응답은 반 변경과 같은 모양. 400 VALIDATION(요일이 비었거나 1~7 밖·겹침, fromDate 없음·반 시작일 전), 403"
                    + " LICENSE_INACTIVE(그 권 사용 기간 밖), 다른 학원 반은 404, 교사는 담당 아닌 반도 404 — 모두 아무것도 바꾸지 않음. 감사 로그에 남는다(바뀐"
                    + " 것이 없으면 남지 않음). X-CSRF 필요")
    @PutMapping("/{id}/weekdays")
    @RolesAllowed("TEACHER")
    public ClassResponse changeWeekdays(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody ClassWeekdaysRequest request) {
        return service.changeWeekdays(Principals.academyId(jwt), Principals.userId(jwt), id, request);
    }

    @Operation(
            summary = "가입 코드 재발급",
            description = "옛 코드로는 새로 입장할 수 없고, 이미 로그인한 학생은 그대로. 감사 로그에 남는다. 다른 학원 반은 404, 교사는 담당 아닌 반도 404. X-CSRF 필요")
    @PostMapping("/{id}/access-code/regenerate")
    @RolesAllowed("TEACHER")
    public AccessCodeResponse regenerateAccessCode(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return service.regenerateAccessCode(Principals.academyId(jwt), Principals.userId(jwt), id);
    }
}
