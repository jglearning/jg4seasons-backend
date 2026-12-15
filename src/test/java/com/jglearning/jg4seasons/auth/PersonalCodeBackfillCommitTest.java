package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 백필과 다른 트랜잭션이 겹치는 장면(ADR 0054, 리뷰 1). 학생 로그인은 개인 코드 행의 last_used_at을 바꾼다. 로그인 트랜잭션이 행을 읽은 뒤 fill이 커밋되면, 로그인의
 * UPDATE가 바뀐 칸만 써야 fill이 채운 암호문이 남는다. 커밋이 필요해 테스트 트랜잭션 없이 돌리고 넣은 데이터는 끝에 지운다.
 */
@IntegrationTest
class PersonalCodeBackfillCommitTest {

    static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");

    @Autowired
    PersonalCodeBackfill backfill;

    @Autowired
    AuthIdentityRepository identities;

    @Autowired
    PersonalCodeHasher hasher;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;
    long studentId;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        academyId = data.academy("백필 커밋 학원");
        studentId = data.student(academyId, "가나");
        jdbc.update(
                "insert into auth_identity (user_id, provider, identifier, issued_at) values (?, 'personal_code', ?, ?)",
                studentId,
                hasher.hash(academyId, "0420"),
                Timestamp.from(NOW));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from auth_identity where user_id = ?", studentId);
        jdbc.update("delete from `user` where academy_id = ?", academyId);
        jdbc.update("delete from academy where id = ?", academyId);
    }

    @Test
    void 로그인이_행을_읽은_뒤_fill이_커밋돼도_암호문이_남는다() throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                AuthIdentity login = identities
                        .findByUserIdAndProvider(studentId, AuthProvider.PERSONAL_CODE)
                        .orElseThrow(); // 로그인 트랜잭션: 암호문 없는 행을 읽음
                try {
                    other.submit(backfill::fill).get(60, TimeUnit.SECONDS); // 다른 트랜잭션에서 fill 커밋
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                login.markUsed(NOW.plusSeconds(60)); // 커밋 때 UPDATE
            });
        } finally {
            other.shutdownNow();
        }

        Integer version = jdbc.queryForObject(
                "select code_key_version from auth_identity where user_id = ? and provider = 'personal_code'",
                Integer.class,
                studentId);
        assertThat(version).isNotNull();
    }
}
