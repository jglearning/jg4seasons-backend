package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 교사 관리 범위는 학원 잠금 뒤에 계산한다(ADR 0056). 잠금 전에 계산하면, 다른 트랜잭션이 학원 잠금을 쥐고 그 교사를 담당에서 빼는 사이 낡은 범위(아직 담당)로
 * 통과한다. 두 트랜잭션을 실제로 겹쳐 "빠진 교사의 변경이 404"인지 본다. 커밋되는 요청이라 넣은 데이터는 끝에 지운다
 */
@IntegrationTest
class TeacherScopeLockOrderCommitTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AcademyDirectory academies;

    @Autowired
    PlatformTransactionManager transactionManager;

    long academyId;
    long teacherId;
    long classId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("잠금 순서 학원");
        teacherId = data.staff(academyId, "가교사", "teacher");
        classId = data.clazz(academyId, "L2-B1", "잠금 반", TestData.uniqueAccessCode(), "active");
        data.assignTeacher(classId, teacherId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from audit_log where academy_id = ?", academyId);
        jdbc.update("delete from class_teacher where class_id = ?", classId);
        jdbc.update("delete from class_session where class_id = ?", classId);
        jdbc.update("delete from `class` where academy_id = ?", academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 학원_잠금을_기다린_교사의_변경은_그사이_빠진_담당으로_404() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicReference<Future<Integer>> second = new AtomicReference<>();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                academies.lockForAdminWrite(academyId);
                jdbc.update("delete from class_teacher where class_id = ? and user_id = ?", classId, teacherId);
                second.set(pool.submit(this::renameAsTeacher));
                awaitBlockedOnAcademyLock();
            });

            assertThat(second.get().get(10, TimeUnit.SECONDS)).isEqualTo(404);
            assertThat(jdbc.queryForObject("select name from `class` where id = ?", String.class, classId))
                    .isEqualTo("잠금 반");
        } finally {
            // 실패해도 두 번째 요청이 끝난 뒤 정리(@AfterEach)가 돌게 기다린다
            Future<Integer> pending = second.get();
            if (pending != null) {
                try {
                    pending.get(10, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 결과는 위 단언이 본다. 여기서는 끝나기만 기다린다
                }
            }
            pool.shutdownNow();
        }
    }

    private int renameAsTeacher() {
        return mvc.patch()
                .uri("/api/v1/admin/classes/" + classId)
                .cookie(cookies.access(teacherId, UserRole.TEACHER, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"바뀐 이름\"}")
                .exchange()
                .getResponse()
                .getStatus();
    }

    /**
     * 두 번째 요청이 학원 행 FOR UPDATE에서 기다리는 중인지 본다. 테스트 DB 계정은 PROCESS 권한이 없어 잠금 대기 표를 못 읽지만, 같은 계정의 연결은
     * processlist에 보인다 — 실행 중인 문장이 학원 잠금이면 대기 중
     */
    private void awaitBlockedOnAcademyLock() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from information_schema.processlist where id <> connection_id()"
                            + " and info like '%from academy%for update%'",
                    Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("두 번째 요청이 학원 잠금에서 기다리지 않았다");
    }
}
