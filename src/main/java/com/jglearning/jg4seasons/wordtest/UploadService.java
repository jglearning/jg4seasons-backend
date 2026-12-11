package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.infra.storage.PhotoStorage;
import com.jglearning.jg4seasons.infra.storage.UploadTicket;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.wordtest.web.dto.UploadResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * D-1 업로드 주소 발급. 검사는 기능 → 회차 → 열림 → 형식 → 크기 → 학생 하루 발급 한도(문항·영역별 하루 횟수는 제출에서). 한도는 검사와 서명을 모두 지난 요청만 센다.
 * 크기를 주면 그 길이로 서명해 저장소가 다른 크기의 PUT을 거부한다. 주소만 만들고 DB에는 아무것도 쓰지 않는다 — 올라간 사진은 제출 때 HeadObject로도 확인한다(크기 없이
 * 서명한 주소, 같은 크기로 덮어쓴 사진)
 */
@Service
@Transactional(readOnly = true)
public class UploadService {

    static final Duration UPLOAD_TTL = Duration.ofMinutes(5);

    private final WordTestAccess access;
    private final PhotoStorage storage;
    private final UploadLimiter limiter;

    /** 크기 없이 발급한 주소 수. 프론트 배포 뒤 0으로 떨어지는지 보고 필수 전환(#138) 시점을 정한다 */
    private final Counter unsized;

    UploadService(WordTestAccess access, PhotoStorage storage, UploadLimiter limiter, MeterRegistry registry) {
        this.access = access;
        this.storage = storage;
        this.limiter = limiter;
        this.unsized = Counter.builder("jg4seasons.wordtest.upload.unsized")
                .description("크기(size) 없이 발급한 단어시험 업로드 주소 수")
                .register(registry);
    }

    /** size는 바이트. null이면 크기 없이 서명(선택 칸인 동안 — 필수 전환은 #138) */
    public UploadResponse issue(long academyId, long studentId, String lessonCode, String contentType, Long size) {
        access.requireOpenLesson(academyId, studentId, lessonCode);
        String key = ImageKeys.newKey(academyId, studentId, contentType)
                .orElseThrow(() -> new ApiException(WordTestErrorCode.INVALID_IMAGE, "JPEG·PNG 사진만 올릴 수 있어요"));
        OptionalLong length = checkedSize(size);
        // 서명 뒤에 센다: 서명은 로컬 계산이라 한도에 걸린 요청의 주소는 응답 없이 버려진다. 서명 실패(500)는 세지 않는다(프리토킹 발급 한도와 같은 규칙)
        UploadTicket ticket = storage.presignPut(key, contentType, length, UPLOAD_TTL);
        limiter.acquire(academyId, studentId);
        if (length.isEmpty()) {
            unsized.increment();
        }
        return new UploadResponse(ticket.uploadUrl().toString(), key, ticket.headers(), ticket.expiresAt());
    }

    /**
     * 제출 검사(SubmissionService)와 같은 상한(MAX_BYTES)·하한(1바이트). 업로드에서 통과한 크기가 제출에서 막히지 않게. 0 이하 문구는 제출과 같고, 5MB 초과
     * 문구는 "올릴"(제출은 "낼")
     */
    private static OptionalLong checkedSize(Long size) {
        if (size == null) {
            return OptionalLong.empty();
        }
        if (size <= 0) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "사진이 비어 있어요. 다시 올려 주세요");
        }
        if (size > SubmissionService.MAX_BYTES) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "5MB 이하 사진만 올릴 수 있어요");
        }
        return OptionalLong.of(size);
    }
}
