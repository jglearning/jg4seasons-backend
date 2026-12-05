package com.jglearning.jg4seasons.teacher;

import java.util.List;
import org.springframework.http.ResponseCookie;

/** 미리보기 들어가기 결과: 응답 본문 값 + 내려보낼 학생 쿠키(값은 로그에 남기지 않는다). */
public record PreviewEntry(
        long studentId, String studentName, long classId, String className, List<ResponseCookie> cookies) {

    @Override
    public String toString() {
        return "PreviewEntry[studentId=" + studentId + ", classId=" + classId + "]";
    }
}
