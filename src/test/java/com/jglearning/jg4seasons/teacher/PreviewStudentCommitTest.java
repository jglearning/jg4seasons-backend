package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 실제로 커밋되는 미리보기 학생 만들기(ADR 0047, #112). 같은 교사가 같은 반을 동시에 두 번 열어도 학생은 하나 — 잠금 전 범위 확인(일반 읽기)이 스냅숏을 잡으므로
 * 소속 찾기가 잠금 읽기여야 한다. 넣은 데이터는 끝에 지운다.
 */
@IntegrationTest
class PreviewStudentCommitTest {

    /** 엇갈림은 확률적이라 여러 번 돌린다 */
    static final int ROUNDS = 10;

    @Autowired
    PreviewStudentService service;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long teacherId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("미리보기 커밋 학원");
        teacherId = data.staff(academyId, "김교사", "teacher");
    }

    @AfterEach
    void cleanUp() {
        String classes = "(select id from (select id from `class` where academy_id = " + academyId + ") c)";
        jdbc.update("delete from class_preview where academy_id = ?", academyId);
        jdbc.update("delete from class_teacher where class_id in " + classes);
        jdbc.update("delete from `class` where academy_id = ?", academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 동시에_두번_ensure해도_학생_하나() throws Exception {
        TestData data = new TestData(jdbc);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                long classId = data.clazz(academyId, "L2-B1", "반 " + round, TestData.uniqueAccessCode(), "active");
                data.assignTeacher(classId, teacherId);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Long>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        return service.ensure(academyId, teacherId, classId);
                    }));
                }
                start.countDown();
                long first = results.get(0).get(30, TimeUnit.SECONDS);
                long second = results.get(1).get(30, TimeUnit.SECONDS);

                assertThat(second).as("round %d", round).isEqualTo(first);
                assertThat(jdbc.queryForObject(
                                "select count(*) from class_preview where class_id = ?", Long.class, classId))
                        .as("round %d", round)
                        .isEqualTo(1);
            }
            assertThat(jdbc.queryForObject(
                            "select count(*) from `user` where academy_id = ? and role = 'preview_student'",
                            Long.class,
                            academyId))
                    .isEqualTo(ROUNDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
