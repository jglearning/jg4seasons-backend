package com.jglearning.jg4seasons.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 매시간 10분(한국 시각)에 일별 사용량 저장(ADR 0041). 앱이 그 시각에 꺼져 있었거나 한 번 실패해도 다음 시각에 빠진 날을 채운다. 채점 워커와 따로 켜고 끈다 — 이 설정에도
 * {@code @EnableScheduling}(채점을 꺼도 돈다). 테스트는 {@code jg4seasons.usage.daily.scheduled=false}로 끄고 runOnce()를 직접 부른다
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "jg4seasons.usage.daily.scheduled", havingValue = "true", matchIfMissing = true)
class UsageDailyScheduler {

    private static final Logger log = LoggerFactory.getLogger(UsageDailyScheduler.class);

    private final UsageDailyJob job;

    UsageDailyScheduler(UsageDailyJob job) {
        this.job = job;
    }

    @Scheduled(cron = "0 10 * * * *", zone = "Asia/Seoul")
    void tick() {
        try {
            int inserted = job.runOnce();
            if (inserted > 0) {
                log.info("일별 사용량 저장 rows={}", inserted);
            }
        } catch (RuntimeException e) {
            // 학원 목록 읽기·DB 시간대 확인처럼 학원별 처리 밖의 실패. Spring 기본 문구(채점 워커와 같음) 대신 사용량 문구로 남긴다
            log.error("일별 사용량 실행 실패, 다음 실행에서 빠진 날을 채움", e);
        }
    }
}
