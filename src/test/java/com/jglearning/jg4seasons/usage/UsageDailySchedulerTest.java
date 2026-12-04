package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.MutableClock;
import java.io.IOException;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 매시간 10분(한국 시각)에 저장 작업을 돌린다. 채점 워커와 따로 켜고 끈다(채점을 꺼도 사용량은 돈다). 스레드 2개 — 1초마다 도는 채점 워커와 줄 서지 않게. 테스트 프로파일은 끄고
 * runOnce를 직접 부른다.
 */
@ExtendWith(OutputCaptureExtension.class)
class UsageDailySchedulerTest {

    static final Instant NOW = Instant.parse("2026-12-03T16:10:00Z");

    static final DailyRows ROWS = new DailyRows() {
        @Override
        public Set<LocalDate> savedDates(long academyId, LocalDate from, LocalDate to) {
            return Set.of();
        }

        @Override
        public boolean insertIfAbsent(long academyId, LocalDate day, UsageCounts counts) {
            return false;
        }

        @Override
        public long dbUtcOffsetSeconds() {
            return 0;
        }
    };

    static final UsageDailyJob JOB =
            new UsageDailyJob(new MutableClock(NOW), List::of, (id, day, enrolled) -> null, ROWS);

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withBean(UsageDailyJob.class, () -> JOB)
            .withUserConfiguration(UsageDailyScheduler.class);

    @Test
    void 속성이_없으면_예약이_켜진다() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(UsageDailyScheduler.class);
            assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class);
        });
    }

    @Test
    void false면_예약하지_않는다() {
        runner.withPropertyValues("jg4seasons.usage.daily.scheduled=false").run(context -> {
            assertThat(context).doesNotHaveBean(UsageDailyScheduler.class);
            assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);
        });
    }

    @Test
    void 운영_설정은_예약_스레드_2개와_사용량_예약_켜짐() throws IOException {
        // 아래 스레드 테스트는 값을 스스로 넣는다 — 운영 파일에서 이 줄이 빠지면 스레드 1개로 채점 워커와 줄을 서므로 파일 값을 따로 본다
        PropertySource<?> yaml = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"))
                .getFirst();

        assertThat(yaml.getProperty("spring.task.scheduling.pool.size")).hasToString("2");
        assertThat(yaml.getProperty("jg4seasons.usage.daily.scheduled")).hasToString("true");
    }

    @Test
    void 스레드_수_속성으로_예약_스레드가_2개() {
        runner.withPropertyValues("spring.task.scheduling.pool.size=2")
                .run(context -> assertThat(context.getBean(ThreadPoolTaskScheduler.class)
                                .getScheduledThreadPoolExecutor()
                                .getCorePoolSize())
                        .isEqualTo(2));
    }

    @Test
    void 작업이_예외를_던지면_사용량_문구로_ERROR를_남기고_밖으로_던지지_않는다(CapturedOutput output) {
        UsageDailyJob failing = new UsageDailyJob(
                new MutableClock(NOW),
                () -> {
                    throw new IllegalStateException("학원 목록 실패");
                },
                (id, day, enrolled) -> null,
                ROWS);

        new UsageDailyScheduler(failing).tick();

        assertThat(output.getOut().lines().filter(l -> l.contains("ERROR") && l.contains("일별 사용량 실행 실패")))
                .hasSize(1);
    }

    @Test
    void 매시간_10분_한국_시각() throws NoSuchMethodException {
        Method tick = UsageDailyScheduler.class.getDeclaredMethod("tick");
        Scheduled scheduled = tick.getAnnotation(Scheduled.class);

        assertThat(scheduled.cron()).isEqualTo("0 10 * * * *");
        assertThat(scheduled.zone()).isEqualTo("Asia/Seoul");
    }
}
