package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.mysql.MySQLContainer;

/**
 * V25(ADR 0057)는 user에 퇴원 시각·퇴원시킨 사람 칸을 더하고, 지금 퇴원한 학생만 그 학생의 마지막 STUDENT_DEACTIVATE 감사 행(같은 학원, 가장 큰 id)으로
 * 채운다. 행위자는 user에 있을 때만. 앱 DB는 이미 최신이라 빈 DB를 V24까지 올리고 → 데이터 → V25(V21GradingModeBackfillTest와 같은 방식)
 */
@IntegrationTest
class V25DeactivatedBackfillTest {

    static final String DB = "v25_backfill";
    static final LocalDateTime T1 = LocalDateTime.of(2026, 3, 2, 9, 0, 0);
    static final LocalDateTime T2 = LocalDateTime.of(2026, 4, 6, 10, 30, 0);
    static final LocalDateTime OLD = LocalDateTime.of(2026, 1, 5, 8, 0, 0);

    @Autowired
    MySQLContainer mysql;

    @BeforeEach
    void createDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
            st.execute("create database " + DB + " character set utf8mb4 collate utf8mb4_0900_ai_ci");
        }
        migrate("24");
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
        }
    }

    @Test
    void 퇴원_복귀_다시_퇴원한_학생은_마지막_퇴원_행으로_채워진다() throws SQLException {
        long academy = academy("가 학원");
        long a = user(academy, "admin", "가관리자", "active");
        long b = user(academy, "teacher", "나교사", "active");
        long student = user(academy, "student", "가학생", "inactive");
        audit(academy, a, "STUDENT_DEACTIVATE", student, T1);
        audit(academy, a, "STUDENT_MOVE", student, T2.plusDays(1)); // 다른 동작은 무시
        audit(academy, b, "STUDENT_DEACTIVATE", student, T2);

        migrate("25");

        assertThat(deactivatedAt(student)).isEqualTo(T2);
        assertThat(deactivatedBy(student)).isEqualTo(b);
    }

    @Test
    void 감사_행_없는_퇴원생은_null() throws SQLException {
        long academy = academy("가 학원");
        long student = user(academy, "student", "가학생", "inactive");

        migrate("25");

        assertThat(deactivatedAt(student)).isNull();
        assertThat(deactivatedBy(student)).isNull();
    }

    @Test
    void 감사_행위자가_user에_없으면_시각만_채운다() throws SQLException {
        long academy = academy("가 학원");
        long student = user(academy, "student", "가학생", "inactive");
        try (Connection c = root(DB);
                Statement st = c.createStatement()) {
            st.execute("set foreign_key_checks = 0"); // 감사 actor_id FK가 있어 운영에서는 생기지 않는 행
            insertAudit(c, academy, 999_999, "STUDENT_DEACTIVATE", student, T1);
        }

        migrate("25");

        assertThat(deactivatedAt(student)).isEqualTo(T1);
        assertThat(deactivatedBy(student)).isNull();
    }

    @Test
    void 활성_학생과_직원은_null() throws SQLException {
        long academy = academy("가 학원");
        long a = user(academy, "admin", "가관리자", "active");
        long back = user(academy, "student", "돌아온학생", "active");
        long idleTeacher = user(academy, "teacher", "쉬는교사", "inactive");
        long preview = user(academy, "preview_student", "미리보기", "inactive");
        audit(academy, a, "STUDENT_DEACTIVATE", back, T1); // 되살아난 학생의 옛 퇴원 행
        audit(academy, a, "STUDENT_DEACTIVATE", idleTeacher, T1);
        audit(academy, a, "STUDENT_DEACTIVATE", preview, T1);

        migrate("25");

        assertThat(deactivatedAt(back)).isNull();
        assertThat(deactivatedAt(idleTeacher)).isNull();
        assertThat(deactivatedAt(preview)).isNull();
    }

    @Test
    void 다른_학원_감사_행은_쓰지_않는다() throws SQLException {
        long mine = academy("가 학원");
        long other = academy("나 학원");
        long otherAdmin = user(other, "admin", "나관리자", "active");
        long student = user(mine, "student", "가학생", "inactive");
        audit(other, otherAdmin, "STUDENT_DEACTIVATE", student, T1);

        migrate("25");

        assertThat(deactivatedAt(student)).isNull();
    }

    @Test
    void 채우기는_updated_at을_바꾸지_않는다() throws SQLException {
        long academy = academy("가 학원");
        long a = user(academy, "admin", "가관리자", "active");
        long student = user(academy, "student", "가학생", "inactive");
        audit(academy, a, "STUDENT_DEACTIVATE", student, T1);
        exec("update `user` set updated_at = ? where id = ?", Timestamp.valueOf(OLD), student);

        migrate("25");

        assertThat(deactivatedAt(student)).isEqualTo(T1);
        assertThat(timestamp("select updated_at from `user` where id = " + student))
                .isEqualTo(OLD);
    }

    @Test
    void 활성인데_시각이_있으면_CHECK가_거부한다() throws SQLException {
        long academy = academy("가 학원");
        long student = user(academy, "student", "가학생", "active");

        migrate("25");

        assertThatThrownBy(
                        () -> exec("update `user` set deactivated_at = ? where id = ?", Timestamp.valueOf(T1), student))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ck_user_deactivated_inactive");
    }

    @Test
    void 퇴원시킨_사람_행을_지우면_칸이_null이_된다() throws SQLException {
        long academy = academy("가 학원");
        long a = user(academy, "admin", "가관리자", "active");
        long student = user(academy, "student", "가학생", "inactive");
        audit(academy, a, "STUDENT_DEACTIVATE", student, T1);
        migrate("25");
        assertThat(deactivatedBy(student)).isEqualTo(a);

        exec("delete from audit_log where actor_id = ?", a);
        exec("delete from `user` where id = ?", a);

        assertThat(deactivatedAt(student)).isEqualTo(T1);
        assertThat(deactivatedBy(student)).isNull();
    }

    private long academy(String name) throws SQLException {
        return insert(
                "insert into academy (name, slug, status) values (?, ?, 'active')",
                name,
                "s" + System.nanoTime() % 1_000_000_000L);
    }

    private long user(long academy, String role, String name, String status) throws SQLException {
        return insert(
                "insert into `user` (academy_id, role, name, status) values (?, ?, ?, ?)", academy, role, name, status);
    }

    private void audit(long academy, long actor, String action, long student, LocalDateTime at) throws SQLException {
        try (Connection c = root(DB)) {
            insertAudit(c, academy, actor, action, student, at);
        }
    }

    private static void insertAudit(
            Connection c, long academy, long actor, String action, long student, LocalDateTime at) throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement("insert into audit_log (academy_id, actor_id, action, target_type,"
                        + " target_id, created_at) values (?, ?, ?, 'student', ?, ?)")) {
            ps.setLong(1, academy);
            ps.setLong(2, actor);
            ps.setString(3, action);
            ps.setLong(4, student);
            ps.setTimestamp(5, Timestamp.valueOf(at));
            ps.executeUpdate();
        }
    }

    private long insert(String sql, Object... args) throws SQLException {
        try (Connection c = root(DB);
                PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, args);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private void exec(String sql, Object... args) throws SQLException {
        try (Connection c = root(DB);
                PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            ps.executeUpdate();
        }
    }

    private static void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }

    private LocalDateTime deactivatedAt(long id) throws SQLException {
        return timestamp("select deactivated_at from `user` where id = " + id);
    }

    private Long deactivatedBy(long id) throws SQLException {
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("select deactivated_by from `user` where id = " + id)) {
            rs.next();
            long value = rs.getLong(1);
            return rs.wasNull() ? null : value;
        }
    }

    private LocalDateTime timestamp(String sql) throws SQLException {
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            Timestamp t = rs.getTimestamp(1);
            return t == null ? null : t.toLocalDateTime();
        }
    }

    private void migrate(String target) {
        Flyway.configure()
                .dataSource(url(DB), "root", mysql.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private Connection root(String db) throws SQLException {
        return DriverManager.getConnection(url(db), "root", mysql.getPassword());
    }

    /** 컨테이너 JDBC URL의 DB 이름만 바꾼다(쿼리 문자열 유지) */
    private String url(String db) {
        String url = mysql.getJdbcUrl();
        int slash = url.indexOf('/', "jdbc:mysql://".length());
        int query = url.indexOf('?', slash);
        return url.substring(0, slash + 1) + db + (query < 0 ? "" : url.substring(query));
    }
}
