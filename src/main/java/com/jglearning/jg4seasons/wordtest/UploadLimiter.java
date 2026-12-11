package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.infra.ratelimit.FixedWindowCounter;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/**
 * D-1 업로드 주소 발급 한도: 학생마다 학원 날짜 하루 DAILY_LIMIT회(인메모리, 서버 재시작 때 초기화 — ADR-22와 같은 전제). 영역·회차는 요청에 없거나 세는
 * 단위로 쓰면 열린 회차 수만큼 한도가 늘어나 학생 단위로 센다(#135)
 */
@Component
class UploadLimiter {

    static final int DAILY_LIMIT = 50;

    /**
     * 하루는 키의 날짜로 끊는다. 창은 지난 날짜 키를 끝난 칸으로 만드는 용도라 하루보다 길게(서머타임 25시간짜리 날에도 같은 날짜 안에서 창이 먼저 끝나지 않게). 끝난 칸은 키
     * 수가 정리 기준(FixedWindowCounter.SWEEP_THRESHOLD)을 넘을 때 지워진다
     */
    private static final Duration WINDOW = Duration.ofDays(2);

    private final Clock clock;
    private final AcademyDirectory academies;
    private final FixedWindowCounter counter;

    /** 제출 3회 한도와 code(DAILY_LIMIT)가 같아 로그로는 가려내기 어려워 따로 센다(#135 리뷰 4) */
    private final Counter limitReached;

    UploadLimiter(Clock clock, AcademyDirectory academies, MeterRegistry registry) {
        this.clock = clock;
        this.academies = academies;
        this.counter = new FixedWindowCounter(clock, DAILY_LIMIT, WINDOW);
        this.limitReached = Counter.builder("jg4seasons.wordtest.upload.limit.reached")
                .description("단어시험 업로드 주소 발급 한도에 걸린 횟수")
                .register(registry);
    }

    /** 한 번 센다. 오늘(학원 날짜) 이미 DAILY_LIMIT회면 429 DAILY_LIMIT */
    void acquire(long academyId, long studentId) {
        LocalDate today = LocalDate.now(clock.withZone(academies.zoneOf(academyId)));
        if (!counter.tryAcquire(studentId + ":" + today)) {
            limitReached.increment();
            throw new ApiException(CommonErrorCode.DAILY_LIMIT, "오늘은 사진을 더 올릴 수 없어요");
        }
    }
}
