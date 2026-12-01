package com.jglearning.jg4seasons.listening.web;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * flush로 받은 구간 수와 그중 버린 구간 수. 버린 구간이 있어도 응답은 200이라 HTTP 지표로는 누락이 보이지 않는다.
 *
 * <p>시작할 때 0으로 만든다. 라벨은 붙이지 않는다(학원·학생·트랙 등 — 개인정보와 시계열 증가).
 */
@Component
class FlushMetrics {

    private final Counter received;
    private final Counter dropped;

    FlushMetrics(MeterRegistry registry) {
        received = Counter.builder("jg4seasons.listening.segments.received")
                .description("처리에 성공한 flush로 받은 구간 수(중복 재전송 포함)")
                .register(registry);
        dropped = Counter.builder("jg4seasons.listening.segments.dropped")
                .description("받은 구간 중 서버가 버린 수(정상 중복 재전송 제외)")
                .register(registry);
    }

    /** FlushService가 정상으로 끝난 뒤(커밋 뒤)에만 부른다. 실패하거나 롤백된 요청은 세지 않는다 */
    void recordSegments(int received, int dropped) {
        this.received.increment(received);
        this.dropped.increment(dropped);
    }
}
