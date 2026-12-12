package com.jglearning.jg4seasons.teacher.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixClass;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixLesson;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixStudent;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 교사 단어시험 매트릭스(T-03 단어시험 탭, #140). 행 = 학생, 열 = 회차(4.2 청취 매트릭스와 같은 열·학생), 칸 = 요청한 영역의 마지막 제출 */
public record TeacherWordTestMatrix(
        @JsonProperty("class") @Schema(name = "class", requiredMode = Schema.RequiredMode.REQUIRED)
        MatrixClass clazz,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "요청 범위의 실제 수업(휴강 제외), seq 순 — 4.2와 같은 열")
        List<WordTestMatrixSession> sessions,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "현재 소속 학생(이름 순) — 4.2와 같은 학생")
        List<MatrixStudent> students,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "학생 id(문자열) → 회차 코드 → 그 학생·회차·요청 영역의 마지막 제출. 학생 키는 항상 있다(빈 객체 가능)."
                        + " 회차 키는 제출이 있을 때만 — opened·hasTest와 무관하게 제출이 있으면 온다")
        Map<String, Map<String, TeacherWordTestSummary>> cells,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "오늘 회차(isCurrent)의 요청 영역 요약. 오늘 회차가 범위 밖이거나, 개강 전이거나, 그 회차에 이 영역 문항이 없으면 null")
        WordTestMatrixSummary summary) {

    public record WordTestMatrixSession(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "진도표 행 번호(휴강 행도 번호를 차지한다)")
            int seq,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "열 머리글은 code 끝(07 → 7회, S1 → 보충 1). number는 정렬용")
            MatrixLesson lesson,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            LocalDate scheduledDate,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"scheduled", "done"},
                    description = "done = 이 회차 수업 날짜가 오늘(학원 날짜) 이전(응답 때 계산, 진도표 4.5와 같은 기준). 휴강 행만 남은 회차는 열이 없다")
            String status,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "오늘 회차인가")
            boolean isCurrent,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "회차가 열렸는가(학원 날짜·allowFutureLessons 포함 — 학생 화면과 같은 규칙). false면 '수업 전'")
            boolean opened,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 회차에 요청한 영역 문항이 있는가. false면 시험 없음")
            boolean hasTest) {}

    public record WordTestMatrixSummary(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "오늘 회차에 이 영역을 낸 학생 수(마지막 제출 상태 무관)")
            int submitted,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "그중 마지막 제출이 confirming(스스로 채점 표시 대기)인 학생 수")
            int confirming) {}
}
