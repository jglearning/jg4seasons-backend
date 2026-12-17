package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.api.AccountStatus;
import com.jglearning.jg4seasons.auth.api.NewStaff;
import com.jglearning.jg4seasons.auth.api.StaffAccounts;
import com.jglearning.jg4seasons.auth.api.StaffChange;
import com.jglearning.jg4seasons.auth.api.StaffRole;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import com.jglearning.jg4seasons.auth.api.StudentChange;
import com.jglearning.jg4seasons.auth.token.RefreshOutcome;
import com.jglearning.jg4seasons.auth.token.RefreshTokenService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인과 계정 변경이 겹치는 장면(ADR 0057 보강). 로그인은 사용자 행을 잠금 없이 읽고 last_login_at만 바꾼다. 읽은 뒤 퇴원·비활성화가 커밋되면, 로그인의 UPDATE가
 * 바뀐 칸만 써야 그 변경이 남는다. 커밋이 필요해 테스트 트랜잭션 없이 돌리고 넣은 데이터는 끝에 지운다.
 */
@IntegrationTest
class UserConcurrentWriteCommitTest {

    static final Instant LOGIN_AT = Instant.parse("2026-12-17T03:00:00Z");
    static final LocalDateTime LOGIN_AT_UTC = LocalDateTime.ofInstant(LOGIN_AT, ZoneOffset.UTC);
    static final String PERSONAL_CODE = "0420";
    static final String PASSWORD = "test-password-168";
    static final String IP = "198.51.100.168";

    @Autowired
    StudentLoginService studentLogin;

    @Autowired
    StaffLoginService staffLogin;

    @Autowired
    StudentAccounts students;

    @Autowired
    StaffAccounts staff;

    @Autowired
    PersonalCodeStore codeStore;

    @Autowired
    RefreshTokenService refreshTokens;

    @Autowired
    MutableClock clock;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long adminId;
    long teacherId;
    long studentId;
    String accessCode;
    String loginId;

    @BeforeEach
    void setUp() {
        clock.set(LOGIN_AT);
        TestData data = new TestData(jdbc);
        academyId = data.academy("로그인 겹침 학원");
        adminId = data.staff(academyId, "가관리자", "admin");
        accessCode = TestData.uniqueAccessCode();
        long classId = data.clazz(academyId, "L2-B1", "가 반", accessCode, "active");
        studentId = data.student(academyId, "가학생");
        data.enroll(classId, studentId);
        codeStore.write(academyId, studentId, PERSONAL_CODE, LOGIN_AT);
        loginId = "overlap" + academyId;
        teacherId = staff.create(academyId, new NewStaff("가교사", loginId, PASSWORD, StaffRole.TEACHER))
                .id();
    }

    @AfterEach
    void cleanUp() {
        clock.reset();
        jdbc.update(
                "delete from enrollment where class_id in (select id from (select id from `class` where academy_id = ?) c)",
                academyId);
        jdbc.update("delete from `class` where academy_id = ?", academyId);
        jdbc.update(
                "delete from refresh_token where user_id in (select id from (select id from `user` where academy_id = ?) u)",
                academyId);
        jdbc.update(
                "delete from auth_identity where user_id in (select id from (select id from `user` where academy_id = ?) u)",
                academyId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 학생_로그인이_행을_읽은_뒤_퇴원이_커밋돼도_퇴원과_새_이름이_남는다() throws Exception {
        String refresh = loginDuring(
                () -> students.change(
                        academyId,
                        studentId,
                        adminId,
                        new StudentChange(
                                Optional.of("나학생"),
                                Optional.empty(),
                                Optional.empty(),
                                Optional.of(AccountStatus.INACTIVE))),
                () -> studentLogin
                        .login(accessCode, PERSONAL_CODE, IP, null)
                        .tokens()
                        .refresh());

        Map<String, Object> row = row(studentId);
        assertThat(row.get("status")).isEqualTo("inactive");
        assertThat(row.get("deactivated_at")).isNotNull();
        assertThat(row.get("deactivated_by")).isEqualTo(adminId);
        assertThat(row.get("name")).isEqualTo("나학생");
        assertThat(row.get("last_login_at")).isEqualTo(LOGIN_AT_UTC);
        // 겹쳐서 받은 refresh로도 로그인을 이어 갈 수 없다
        assertThat(refreshTokens.rotate(refresh)).isInstanceOf(RefreshOutcome.Rejected.class);
    }

    @Test
    void 교사_로그인이_행을_읽은_뒤_비활성화가_커밋돼도_비활성과_새_이름이_남는다() throws Exception {
        String refresh = loginDuring(
                () -> staff.change(
                        academyId,
                        adminId,
                        teacherId,
                        new StaffChange(Optional.of("나교사"), Optional.of(AccountStatus.INACTIVE), Optional.empty())),
                () -> staffLogin.login(loginId, PASSWORD, IP, null).tokens().refresh());

        Map<String, Object> row = row(teacherId);
        assertThat(row.get("status")).isEqualTo("inactive");
        assertThat(row.get("name")).isEqualTo("나교사");
        assertThat(row.get("last_login_at")).isEqualTo(LOGIN_AT_UTC);
        assertThat(refreshTokens.rotate(refresh)).isInstanceOf(RefreshOutcome.Rejected.class);
    }

    private Map<String, Object> row(long userId) {
        return jdbc.queryForMap(
                "select status, name, deactivated_at, deactivated_by, last_login_at from `user` where id = ?", userId);
    }

    /**
     * change가 사용자 행을 쥔 채 login을 다른 스레드에서 시작하고, login이 refresh_token INSERT(FK 부모인 사용자 행 확인)에서 기다리는 것을 본 뒤 커밋한다.
     * 이때 login은 이미 바뀌기 전 사용자를 읽었다. 돌려주는 값 = 로그인이 받은 refresh
     */
    private String loginDuring(Runnable change, Callable<String> login) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicReference<Future<String>> started = new AtomicReference<>();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                change.run();
                started.set(pool.submit(login));
                awaitBlockedOnRefreshInsert(started.get());
            });
            return started.get().get(10, TimeUnit.SECONDS);
        } finally {
            // 실패해도 로그인이 끝난 뒤 정리(@AfterEach)가 돌게 기다린다
            Future<String> pending = started.get();
            if (pending != null) {
                try {
                    pending.get(10, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 결과는 위에서 본다. 여기서는 끝나기만 기다린다
                }
            }
            pool.shutdownNow();
        }
    }

    /** 같은 계정의 연결은 processlist에 보인다 — 실행 중인 문장이 refresh_token INSERT로 남아 있으면 대기 중(TeacherScopeLockOrderCommitTest와 같은 방식) */
    private void awaitBlockedOnRefreshInsert(Future<String> login) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (login.isDone()) {
                throw endedBeforeInsert(login);
            }
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from information_schema.processlist where id <> connection_id()"
                            + " and info like '%insert into refresh_token%'",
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
        throw new AssertionError("로그인이 refresh_token INSERT에서 기다리지 않았다");
    }

    /** 로그인이 거부되거나 예외로 먼저 끝났으면 그 예외를 원인으로 붙인다 */
    private static AssertionError endedBeforeInsert(Future<String> login) {
        try {
            login.get();
            return new AssertionError("로그인이 기다리지 않고 끝났다");
        } catch (ExecutionException e) {
            return new AssertionError("로그인이 refresh_token INSERT 전에 실패했다", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
