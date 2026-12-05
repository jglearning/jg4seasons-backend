package com.jglearning.jg4seasons.auth.api;

import java.util.List;
import org.springframework.http.ResponseCookie;

/**
 * 교사·관리자가 반 화면에서 미리보기 학생으로 들어갈 때의 세션 바꿔 끼우기(ADR 0047·0048). 호출은 teacher.PreviewStudentService만(범위 확인을 거친
 * 미리보기 학생 id로만).
 */
public interface PreviewSessions {

    /**
     * 이 기기의 교사 세션(staffSessionId = access JWT sid)을 끊고 미리보기 학생 쿠키(access·refresh 2시간·csrf, 운영은 음원)를 만든다.
     * staffSessionId가 null(sid 없는 옛 access)이면 교사 세션은 그대로. 그 학원의 활성 미리보기 학생이 아니면 IllegalStateException(교사 세션도
     * 그대로). 호출자 트랜잭션 안에서만
     */
    List<ResponseCookie> open(
            long academyId, long previewStudentId, long staffId, Long staffSessionId, String userAgent);
}
