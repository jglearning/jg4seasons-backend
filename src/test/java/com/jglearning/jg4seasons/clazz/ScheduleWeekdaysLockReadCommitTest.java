package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.clazz.api.ClassSchedules;
import com.jglearning.jg4seasons.clazz.api.ScheduleEntry;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실제로 커밋되는 진도표 편집과 수업 요일(ADR 0059). 진도표 편집은 범위 확인 때 반을 먼저 읽는다 — 그 뒤 다른 트랜잭션이 요일을 바꿔 커밋하면, 반 행 잠금 조회는 이미
 * 읽은 엔티티를 새로 고치지 않아 옛 요일이 남는다. 다음 수업일은 잠금 뒤에 읽은 요일로 계산해야 한다. 넣은 행은 끝에 지운다.
 */
@IntegrationTest
class ScheduleWeekdaysLockReadCommitTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    @Autowired
    ClassSchedules schedules;

    @Autowired
    ClassRepository classes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    TestData data;
    long academyId;
    long classId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("요일 잠금 읽기 학원");
        // 수업 요일 화·목(0101000): 11-10(화) · 11-12(목)
        classId = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        data.session(classId, 1, "L2-B1-01", LocalDate.of(2026, 11, 10), "scheduled");
        data.session(classId, 2, "L2-B1-02", LocalDate.of(2026, 11, 12), "scheduled");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from class_session where class_id = ?", classId);
        jdbc.update("delete from `class` where id = ?", classId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 먼저_읽은_반의_옛_요일이_아니라_잠금_뒤_요일로_민다() {
        List<ScheduleEntry> result = new TransactionTemplate(transactionManager).execute(status -> {
            // 범위 확인 자리: 반 엔티티가 영속성 컨텍스트에 들어가고 이 트랜잭션의 스냅숏이 시작된다
            classes.findByAcademyIdAndId(academyId, classId).orElseThrow();
            // 그사이 다른 트랜잭션이 요일을 수·금으로 바꿔 커밋
            commitInOtherThread("update `class` set weekdays = '0010100' where id = ?", classId);
            return schedules.cancel(academyId, classId, 2, null, true, TODAY);
        });

        assertThat(result).hasSize(3);
        assertThat(result.get(2).scheduledDate())
                .as("11-12(목) 휴강 뒤 다음 수업일: 새 요일이면 11-13(금), 옛 요일이면 11-17(화)")
                .isEqualTo(LocalDate.of(2026, 11, 13));
    }

    private void commitInOtherThread(String sql, Object... args) {
        try {
            CompletableFuture.runAsync(() -> jdbc.update(sql, args)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
