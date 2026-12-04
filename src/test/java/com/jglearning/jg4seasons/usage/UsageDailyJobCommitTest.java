package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 배포 전환 중 앱 두 개가 같은 시각에 돌아도 (학원, 날짜)마다 한 행이고, 두 앱이 센 저장 수의 합이 실제 행 수와 같다. 실제 커밋이 필요해 @Transactional 없이,
 * 끝에 지운다.
 */
@IntegrationTest
class UsageDailyJobCommitTest {

    /** 2026-12-04 01:10 KST */
    static final Instant NOW = Instant.parse("2026-12-03T16:10:00Z");

    @Autowired
    UsageDailyJob job;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    long academyId;

    @AfterEach
    void cleanUp() {
        clock.reset();
        jdbc.update("delete from usage_daily where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 두_앱이_동시에_실행해도_학원_날짜마다_1행() throws Exception {
        clock.set(NOW);
        academyId = new TestData(jdbc).academy("동시 저장 학원");
        // 2026-11-30 16:00 UTC = 한국 12/1 01:00 → 12/1·12/2·12/3
        jdbc.update("update academy set created_at = ? where id = ?", LocalDateTime.of(2026, 11, 30, 16, 0), academyId);
        int before = jdbc.queryForObject("select count(*) from usage_daily", Integer.class);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> runs = List.of(
                    pool.submit(() -> {
                        start.await();
                        return job.runOnce();
                    }),
                    pool.submit(() -> {
                        start.await();
                        return job.runOnce();
                    }));
            start.countDown();
            int inserted = runs.get(0).get(30, TimeUnit.SECONDS) + runs.get(1).get(30, TimeUnit.SECONDS);

            assertThat(jdbc.queryForObject(
                            "select count(*) from usage_daily where academy_id = ?", Integer.class, academyId))
                    .isEqualTo(3);
            assertThat(inserted)
                    .isEqualTo(jdbc.queryForObject("select count(*) from usage_daily", Integer.class) - before);
        } finally {
            pool.shutdownNow();
        }
    }
}
