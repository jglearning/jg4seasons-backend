package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.infra.storage.PhotoStorage;
import com.jglearning.jg4seasons.infra.storage.UploadTicket;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.wordtest.web.dto.UploadResponse;
import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * D-1 업로드 주소 발급. 검사는 기능 → 회차 → 열림 → 형식 → 학생 하루 발급 한도(문항·영역별 하루 횟수는 제출에서). 한도는 검사와 서명을 모두 지난 요청만 센다. 주소만 만들고 DB에는
 * 아무것도 쓰지 않는다 — 올라간 사진은 제출 때 HeadObject로 확인한다(presigned PUT은 크기 상한을 서명에 걸 수 없음)
 */
@Service
@Transactional(readOnly = true)
public class UploadService {

    static final Duration UPLOAD_TTL = Duration.ofMinutes(5);

    private final WordTestAccess access;
    private final PhotoStorage storage;
    private final UploadLimiter limiter;

    UploadService(WordTestAccess access, PhotoStorage storage, UploadLimiter limiter) {
        this.access = access;
        this.storage = storage;
        this.limiter = limiter;
    }

    public UploadResponse issue(long academyId, long studentId, String lessonCode, String contentType) {
        access.requireOpenLesson(academyId, studentId, lessonCode);
        String key = ImageKeys.newKey(academyId, studentId, contentType)
                .orElseThrow(() -> new ApiException(WordTestErrorCode.INVALID_IMAGE, "JPEG·PNG 사진만 올릴 수 있어요"));
        // 서명 뒤에 센다: 서명은 로컬 계산이라 한도에 걸린 요청의 주소는 응답 없이 버려진다. 서명 실패(500)는 세지 않는다(프리토킹 발급 한도와 같은 규칙)
        UploadTicket ticket = storage.presignPut(key, contentType, OptionalLong.empty(), UPLOAD_TTL);
        limiter.acquire(academyId, studentId);
        return new UploadResponse(ticket.uploadUrl().toString(), key, ticket.headers(), ticket.expiresAt());
    }
}
