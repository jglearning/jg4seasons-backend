package com.jglearning.jg4seasons.teacher.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** D-6 제출 상세. graded가 아니면 score·gradedAt은 null이고 items 칸은 아예 없다 */
public record TeacherWordTestDetail(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "L2-B1-01")
        String lessonCode,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"A", "B", "C", "D"})
        String section,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 학생·회차·영역의 몇 번째 제출(1부터)")
        int attemptNo,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "pending·grading이면 채점 중, graded·failed에서 멈춤. confirming은 스스로 채점 제출의 학생 표시 대기(표시하면 graded)."
                                + " submitted는 정답만 보기 제출(채점 없이 끝남, 점수·items 없음). rejected는 2단계(지금은 오지 않음)",
                allowableValues = {"pending", "grading", "confirming", "graded", "rejected", "failed", "submitted"})
        String status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "채점 방식. self 스스로 채점(confirming = 학생 표시 대기), ai 사진 채점(지금 ai는 pending·grading·graded·failed만),"
                                + " view 정답만 보기(늘 submitted). 제출 때 정해진 값으로 학원 설정이 바뀌어도 그대로",
                allowableValues = {"self", "ai", "view"})
        String gradingMode,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "맞은 문항 수. AI 채점은 correct 수, 스스로 채점은 total − 학생이 표시한 틀린 수. graded가 아니면 null")
        Integer score,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 회차·영역의 문항 수(unclear 포함)")
        int total,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제출 시각(UTC)")
        Instant submittedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "채점 끝난 시각(UTC). graded가 아니면 null")
        Instant gradedAt,

        @Schema(
                description = "문항별 결과, 번호 순. graded일 때만 있다(그 밖에는 칸 자체가 없음)",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<TeacherWordTestItem> items,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TeacherWordTestStudentRef student,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description =
                        "답안지 사진 보기 서명 주소(5분). 쿠키 없이 바로 연다. 사진 키가 없거나 저장소가 보기 주소를 주지 않으면(로컬 서버) null. 서명 실패는 null이 아니라 500. 보관 기간이 지나 저장소에서 지운 사진도 주소는 나오고 열면 실패한다(화면은 이미지 로드 실패로 처리)")
        String imageUrl,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "학생이 표시를 고친 횟수(첫 저장 뒤 실제로 바꿔 저장한 횟수, 같은 목록 재전송은 세지 않음). 스스로 채점 제출이 아니거나 표시 전이면 null")
        Integer markEditCount) {}
