package com.jglearning.jg4seasons.usage.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.usage.UsageCounts;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 저장한 값은 바꾸지 않는다(ADR 0041). 새로 넣었을 때만 true */
@IntegrationTest
@Transactional
class UsageDailyStoreTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 3);

    @Autowired
    UsageDailyStore store;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 새_행은_true() {
        long academy = new TestData(jdbc).academy("저장 학원");

        assertThat(store.insertIfAbsent(academy, DAY, new UsageCounts(null, 1, 2, 3)))
                .isTrue();
        assertThat(store.savedDates(academy, DAY.minusDays(1), DAY)).containsExactly(DAY);
    }

    @Test
    void 이미_있는_행에_다른_값으로_넣어도_값이_그대로이고_false() {
        long academy = new TestData(jdbc).academy("저장 학원");
        store.insertIfAbsent(academy, DAY, new UsageCounts(5, 1, 2, 3));

        assertThat(store.insertIfAbsent(academy, DAY, new UsageCounts(9, 9, 9, 9)))
                .isFalse();

        assertThat(jdbc.queryForMap(
                        "select enrolled_students, listened_students, listened_tracks, completed_lessons"
                                + " from usage_daily where academy_id = ? and usage_date = ?",
                        academy,
                        DAY))
                .containsEntry("enrolled_students", 5)
                .containsEntry("listened_students", 1)
                .containsEntry("listened_tracks", 2)
                .containsEntry("completed_lessons", 3);
    }

    @Test
    void DB_세션_시간대_차이는_0() {
        assertThat(store.dbUtcOffsetSeconds()).isZero();
    }
}
