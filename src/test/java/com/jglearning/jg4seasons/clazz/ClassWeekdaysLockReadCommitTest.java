package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.persistence.ClassSessionStore;
import com.jglearning.jg4seasons.infra.audit.AuditActor;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
 * 실제로 커밋되는 수업 요일 변경이 읽는 값(ADR 0059). 요일 변경 트랜잭션이 먼저 무언가를 읽은 뒤(스냅숏 시작·엔티티 적재) 다른 트랜잭션이 커밋하면, 반 행 잠금 뒤의 일반 읽기와 먼저
 * 읽힌 엔티티는 옛 값이다. 진도표와 요일은 잠금 읽기로 가져와야 한다. 순서를 한 트랜잭션 안에서 강제해 매번 같은 결과. 넣은 행은 끝에 지운다.
 */
@IntegrationTest
class ClassWeekdaysLockReadCommitTest {

    @Autowired
    ClassManagement management;

    @Autowired
    ClassRepository classes;

    @Autowired
    ClassSessionStore sessions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    TestData data;
    long academyId;
    long classId;
    AuditActor actor;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("요일 변경 잠금 읽기 학원");
        actor = data.adminActor(academyId);
        // 수업 요일 화·목(0101000), 개강 2026-11-01: 11-10 · 11-12 · 11-17 · 11-19
        classId = data.clazz(academyId, "L2-B1", "가반", TestData.uniqueAccessCode(), "active");
        data.session(classId, 1, "L2-B1-01", LocalDate.of(2026, 11, 10), "scheduled");
        data.session(classId, 2, "L2-B1-02", LocalDate.of(2026, 11, 12), "scheduled");
        data.session(classId, 3, "L2-B1-03", LocalDate.of(2026, 11, 17), "scheduled");
        data.session(classId, 4, "L2-B1-04", LocalDate.of(2026, 11, 19), "scheduled");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from audit_log where academy_id = ?", academyId);
        jdbc.update("delete from class_session where class_id = ?", classId);
        jdbc.update("delete from `class` where id = ?", classId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 먼저_읽은_진도표가_아니라_잠금_뒤_진도표를_다시_놓는다() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 범위 확인 자리: 일반 읽기로 이 트랜잭션의 스냅숏이 시작된다(진도표 4행)
            assertThat(sessions.findByClass(classId)).hasSize(4);
            // 그사이 휴강 + 밀기가 커밋: 11-19 행은 휴강, 같은 회차 새 행 11-24
            inOtherThread(() -> {
                jdbc.update("update class_session set status = 'cancelled' where class_id = ? and seq = 4", classId);
                data.session(classId, 5, "L2-B1-04", LocalDate.of(2026, 11, 24), "scheduled");
            });
            management.changeWeekdays(academyId, classId, List.of(3, 5), LocalDate.of(2026, 11, 10), actor);
        });

        List<Map<String, Object>> rows = jdbc.queryForList(
                "select seq, scheduled_date, status from class_session where class_id = ? order by seq", classId);
        assertThat(rows.stream().map(row -> row.get("scheduled_date").toString()))
                .as("휴강 뒤 생긴 행까지 수·금으로, 휴강 행 11-19는 그대로")
                .containsExactly("2026-11-11", "2026-11-13", "2026-11-18", "2026-11-19", "2026-11-20");
        assertThat(rows.stream().map(row -> row.get("status")))
                .containsExactly("scheduled", "scheduled", "scheduled", "cancelled", "scheduled");
        assertThat(weekdays()).isEqualTo("0010100");
    }

    @Test
    void 먼저_읽은_반의_요일이_잠금_뒤_요일과_다르면_아무것도_바꾸지_않고_중단() {
        // 학원 잠금 없이 반을 먼저 읽은 호출자(지금은 없음): 엔티티의 요일은 옛 값이라, 같은 값을 보내면 요일 저장이 빠지고 진도표만 바뀐다
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    classes.findByAcademyIdAndId(academyId, classId).orElseThrow();
                    inOtherThread(() -> jdbc.update("update `class` set weekdays = '0010100' where id = ?", classId));
                    management.changeWeekdays(academyId, classId, List.of(2, 4), LocalDate.of(2026, 11, 10), actor);
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(weekdays()).as("다른 요청이 커밋한 수·금 그대로").isEqualTo("0010100");
        assertThat(jdbc.queryForList(
                        "select scheduled_date from class_session where class_id = ? order by seq",
                        LocalDate.class,
                        classId))
                .containsExactly(
                        LocalDate.of(2026, 11, 10),
                        LocalDate.of(2026, 11, 12),
                        LocalDate.of(2026, 11, 17),
                        LocalDate.of(2026, 11, 19));
        assertThat(jdbc.queryForObject("select count(*) from audit_log where academy_id = ?", Integer.class, academyId))
                .isZero();
    }

    private String weekdays() {
        return jdbc.queryForObject("select weekdays from `class` where id = ?", String.class, classId);
    }

    private static void inOtherThread(Runnable work) {
        try {
            CompletableFuture.runAsync(work).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("다른 트랜잭션 준비 실패", e);
        }
    }
}
