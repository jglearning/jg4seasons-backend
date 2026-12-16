package com.jglearning.jg4seasons.wordtest.web;

import com.jglearning.jg4seasons.infra.security.Principals;
import com.jglearning.jg4seasons.wordtest.SelfMarkService;
import com.jglearning.jg4seasons.wordtest.SubmissionQueryService;
import com.jglearning.jg4seasons.wordtest.SubmissionService;
import com.jglearning.jg4seasons.wordtest.UploadService;
import com.jglearning.jg4seasons.wordtest.WordTestHubService;
import com.jglearning.jg4seasons.wordtest.WordTestLessonsService;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.web.dto.AnswerKeyResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.SelfMarksRequest;
import com.jglearning.jg4seasons.wordtest.web.dto.SelfMarksResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.SubmissionResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.SubmitRequest;
import com.jglearning.jg4seasons.wordtest.web.dto.SubmitResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.UploadRequest;
import com.jglearning.jg4seasons.wordtest.web.dto.UploadResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.WordTestHubResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.WordTestLessonsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 단어시험 사진 채점 학생 API(S-, 작업 지시 §D). 학생만. 학원·학생은 access 쿠키(JWT)에서만. 그 학원에서 기능이 꺼져 있거나 학생이 허용 반(settings.wordTest.classIds) 밖이면 모두 404 FEATURE_DISABLED. 쓰기는
 * X-CSRF 필요
 */
@RestController
@RolesAllowed("STUDENT")
public class WordTestController {

    private final UploadService uploads;
    private final SubmissionService submissions;
    private final SubmissionQueryService queries;
    private final SelfMarkService selfMarks;
    private final WordTestLessonsService lessons;
    private final WordTestHubService hubs;

    WordTestController(
            UploadService uploads,
            SubmissionService submissions,
            SubmissionQueryService queries,
            SelfMarkService selfMarks,
            WordTestLessonsService lessons,
            WordTestHubService hubs) {
        this.uploads = uploads;
        this.submissions = submissions;
        this.queries = queries;
        this.selfMarks = selfMarks;
        this.lessons = lessons;
        this.hubs = hubs;
    }

    @Operation(
            summary = "회차의 단어시험 영역별 상태(허브)",
            description =
                    "영역 A~D 고정 순서. 영역마다 그 학생의 가장 최근 제출 하나로 state를 정한다(채점 방식이 섞여도). score·total은 done일 때만(정답만 보기 submitted는 null)."
                            + " 문항이 없는 영역은 제출이 남아 있어도 unavailable이고 나머지 칸은 null. 회차 검사는 최근 제출 조회와 같음:"
                            + " 없는 회차·소속 반 진도표에 없음 404 NOT_FOUND, 사용 기간 아님 403 LICENSE_INACTIVE, 수업일 전 423 LESSON_LOCKED."
                            + " 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED")
    @GetMapping("/api/v1/word-tests/lessons/{lessonCode}/hub")
    public WordTestHubResponse getWordTestHub(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "회차 코드", example = "L2-B1-05")
                    @PathVariable
                    @Pattern(regexp = "^[A-Za-z0-9-]{1,10}$", message = "회차 코드 형식이 아니에요")
                    String lessonCode) {
        return hubs.hub(Principals.academyId(jwt), Principals.userId(jwt), lessonCode);
    }

    @Operation(
            summary = "단어시험 회차 목록",
            description = "학생 반(허용 반 설정이 있으면 그 반만) 진도표에서 열린 회차 중 문항이 하나라도 있는 회차. 오늘은 학원 날짜. 사용 기간이 아닌 권의 반은 빠진다."
                    + " 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED")
    @GetMapping("/api/v1/word-tests/lessons")
    public WordTestLessonsResponse listWordTestLessons(@AuthenticationPrincipal Jwt jwt) {
        return lessons.lessons(Principals.academyId(jwt), Principals.userId(jwt));
    }

    @Operation(
            summary = "단어시험 사진 업로드 주소",
            description = "S3에 바로 PUT할 서명 주소(5분)와 제출에 쓸 imageKey. PUT에는 headers를 그대로 넣고 쿠키는 보내지 않는다."
                    + " JPEG·PNG만(그 밖 400 INVALID_IMAGE). size(바이트)를 주면 0 이하·5MB(5,242,880) 초과는 400 INVALID_IMAGE, 그 길이로 서명해 PUT 본문이 다른 크기면"
                    + " 저장소가 403(사진을 다시 줄였으면 주소도 새로). size는 지금 선택(없으면 크기 없이 서명), 곧 필수. 제출 때도 5MB를 확인한다."
                    + " 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED, 없는 회차·진도표에 없는 회차 404 NOT_FOUND, 사용 기간 아님 403 LICENSE_INACTIVE,"
                    + " 수업일 전 423 LESSON_LOCKED, 학생별 하루(학원 날짜) 50회 넘으면 429 DAILY_LIMIT(검사에 걸린 요청·발급 실패는 세지 않음)")
    @PostMapping("/api/v1/word-tests/uploads")
    public UploadResponse issueWordTestUpload(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UploadRequest request) {
        return uploads.issue(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                request.lessonCode(),
                request.contentType(),
                request.size());
    }

    @Operation(
            summary = "단어시험 사진 제출",
            description =
                    "업로드한 사진을 회차·영역의 답안지로 제출한다. 채점 방식은 학원 설정을 따라 제출에 고정된다."
                            + " AI 채점(ai)은 채점 작업을 함께 만들고 바로 돌아간다(status pending, 결과는 제출 조회를 2초 간격으로)."
                            + " 스스로 채점(self, 기본)은 작업 없이 status confirming — 정답 조회(answer-key) 뒤 틀린 번호 저장(self-marks)으로 graded."
                            + " 같은 clientSubmissionId를 다시 보내면 새로 만들지 않고 기존 제출을 200으로(다른 학생이 쓴 값이면 400 VALIDATION)."
                            + " 남의 imageKey·올라가지 않은 사진·5MB 초과·JPEG·PNG 아님 400 INVALID_IMAGE, 그 회차·영역 시험지가 없으면 404 NOT_FOUND,"
                            + " 학생·회차·영역별 하루(학원 날짜) 3회 넘으면 429 DAILY_LIMIT. 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED, 회차 검사는 업로드 주소와 같다")
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "새 제출(AI 채점 pending, 스스로 채점 confirming, 정답만 보기 submitted)"),
        @ApiResponse(responseCode = "200", description = "같은 clientSubmissionId의 기존 제출")
    })
    @PostMapping("/api/v1/word-tests/submissions")
    public ResponseEntity<SubmitResponse> submitWordTest(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SubmitRequest request) {
        SubmissionService.Result result = submissions.submit(
                Principals.academyId(jwt),
                Principals.userId(jwt),
                request.clientSubmissionId(),
                request.lessonCode(),
                request.section(),
                request.imageKey());
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(new SubmitResponse(result.id(), result.status().dbValue()));
    }

    @Operation(
            summary = "단어시험 제출 조회",
            description =
                    "본인 제출만(다른 학생·다른 학원·없는 제출은 404 NOT_FOUND). graded가 아니면 score·gradedAt은 null이고 items 칸이 없다."
                            + " items[].result의 unclear는 글자가 흐리거나 뜻 쓰기(A)에서 허용 답과 달라 판단 못 한 문항(score에 들어가지 않고 total에는 들어감). 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED")
    @GetMapping("/api/v1/word-tests/submissions/{id}")
    public SubmissionResponse getWordTestSubmission(
            @AuthenticationPrincipal Jwt jwt, @Parameter(description = "제출 id") @PathVariable @Positive long id) {
        return queries.get(Principals.academyId(jwt), Principals.userId(jwt), id);
    }

    @Operation(
            summary = "회차·영역의 내 최근 제출",
            description = "그 회차·영역의 마지막 시도. 없으면 204. 모양은 제출 조회와 같다. 그 회차·영역 시험지가 없으면 404 NOT_FOUND,"
                    + " 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED(진입 버튼을 숨길 신호), 회차 검사는 업로드 주소와 같다")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "최근 제출"),
        @ApiResponse(responseCode = "204", description = "제출한 적 없음")
    })
    @GetMapping("/api/v1/word-tests/lessons/{lessonCode}/latest")
    public ResponseEntity<SubmissionResponse> getLatestWordTest(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "회차 코드", example = "L2-B1-05")
                    @PathVariable
                    @Pattern(regexp = "^[A-Za-z0-9-]{1,10}$", message = "회차 코드 형식이 아니에요")
                    String lessonCode,
            @Parameter(description = "영역(1단계는 B)", example = "B") @RequestParam Section section) {
        return queries.latest(Principals.academyId(jwt), Principals.userId(jwt), lessonCode, section)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(
            summary = "스스로 채점·정답만 보기 제출의 정답",
            description = "사진을 제출한 뒤에만 그 영역 정답이 열린다. 번호 순. 스스로 채점(self)은 제출 때 있던 문항만(뒤에 추가된 문항은 없음),"
                    + " 정답만 보기(view)는 그 회차·영역의 지금 문항(제출 뒤 시험지가 바뀌면 개수가 total과 다를 수 있고, 문항이 모두 없어지면 빈 items)."
                    + " 본인 제출이 아니면 404 NOT_FOUND, AI 채점(ai) 제출이면 409 NOT_SELF_GRADING(학원 설정이 바뀌어도 제출 때 방식으로 판단),"
                    + " 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED. 정답을 본 기록은 남기지 않는다")
    @GetMapping("/api/v1/word-tests/submissions/{id}/answer-key")
    public AnswerKeyResponse getWordTestAnswerKey(
            @AuthenticationPrincipal Jwt jwt, @Parameter(description = "제출 id") @PathVariable @Positive long id) {
        return selfMarks.answerKey(Principals.academyId(jwt), Principals.userId(jwt), id);
    }

    @Operation(
            summary = "스스로 채점 틀린 번호 저장",
            description = "보낸 목록이 그 제출의 표시 전체(나머지는 맞음). 첫 저장은 빈 배열이어도 전부 맞음으로 저장하고 status graded."
                    + " 같은 목록을 다시 보내면 바뀌는 것 없이 같은 응답, 다른 목록이면 표시와 점수를 고친다(고친 횟수는 교사 조회에). 고칠 기한은 아직 없다."
                    + " 그 제출에 없는 번호·중복 400 VALIDATION(wrongNos), 본인 제출이 아니면 404 NOT_FOUND,"
                    + " 스스로 채점(self) 제출이 아니면 409 NOT_SELF_GRADING, 기능 꺼짐·허용 반 밖 404 FEATURE_DISABLED")
    @PutMapping("/api/v1/word-tests/submissions/{id}/self-marks")
    public SelfMarksResponse putWordTestSelfMarks(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "제출 id") @PathVariable @Positive long id,
            @Valid @RequestBody SelfMarksRequest request) {
        return selfMarks.save(Principals.academyId(jwt), Principals.userId(jwt), id, request.wrongNos());
    }
}
