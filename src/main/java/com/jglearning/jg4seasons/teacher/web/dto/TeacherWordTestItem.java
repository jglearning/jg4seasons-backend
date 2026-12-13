package com.jglearning.jg4seasons.teacher.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 교사 화면의 문항 결과. 학생 응답과 달리 unclear 문항에도 정답(사진을 보고 판단) */
public record TeacherWordTestItem(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "책의 문항 번호")
        int no,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "문제로 준 쪽(B는 우리말 뜻)", example = "아름다운")
        String prompt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "서버가 읽은 글자. 빈칸·못 읽음·스스로 채점 제출이면 \"\". 뜻 쓰기(A) 허용 답 밖 unclear에는 있음",
                example = "beautful")
        String written,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "correct·wrong·blank·unclear. unclear = 글자가 흐려 판정 못 함, 또는 뜻 쓰기(A)에서 허용 답과 달라 판정 못 함(score에 들어가지 않음, 화면은 \"확인 필요\" — 교사가 written을 보고 판단). 스스로 채점 제출은 학생 표시대로 correct·wrong만",
                allowableValues = {"correct", "wrong", "blank", "unclear"})
        String result,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "정답(unclear에도)", example = "beautiful")
        String answer) {}
