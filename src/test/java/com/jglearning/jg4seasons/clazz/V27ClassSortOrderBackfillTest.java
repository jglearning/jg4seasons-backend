package com.jglearning.jg4seasons.clazz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.mysql.MySQLContainer;

/**
 * V27(ADR 0061)은 class에 순서 칸을 더하고 기존 반을 id로 채운다(목록 순서가 배포 전과 같게). 앱 DB는 이미 최신이라 빈 DB를 V26까지 올리고 → 반 → V27
 * (V25DeactivatedBackfillTest와 같은 방식)
 */
@IntegrationTest
class V27ClassSortOrderBackfillTest {

    static final String DB = "v27_backfill";
    static final String INSERT_CLASS = "insert into `class` (academy_id, book_id, name, start_date, weekdays,"
            + " access_code, code_issued_at, allow_future_lessons, status)"
            + " values (?, ?, ?, '2026-11-02', '1010000', ?, '2026-11-01 00:00:00', false, 'active')";

    @Autowired
    MySQLContainer mysql;

    @BeforeEach
    void createDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
            st.execute("create database " + DB + " character set utf8mb4 collate utf8mb4_0900_ai_ci");
        }
        migrate("26");
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
        }
    }

    @Test
    void 기존_반은_id가_순서가_된다() throws SQLException {
        long academy = academy("가 학원");
        long other = academy("나 학원");
        long a = clazz(academy, "가반", "V27AAAA1");
        long b = clazz(other, "나반", "V27AAAA2");
        long c = clazz(academy, "다반", "V27AAAA3");

        migrate("27");

        assertThat(sortOrder(a)).isEqualTo((int) a);
        assertThat(sortOrder(b)).isEqualTo((int) b);
        assertThat(sortOrder(c)).isEqualTo((int) c);
        assertThat(sortOrder(a)).isLessThan(sortOrder(c));
    }

    @Test
    void 채우기가_반의_수정_시각을_바꾸지_않는다() throws SQLException {
        long academy = academy("가 학원");
        long a = clazz(academy, "가반", "V27AAAA5");
        exec("update `class` set updated_at = '2026-11-03 04:05:06' where id = ?", a);

        migrate("27");

        assertThat(sortOrder(a)).isEqualTo((int) a);
        assertThat(updatedAt(a)).isEqualTo("2026-11-03 04:05:06");
    }

    @Test
    void 순서_칸은_NOT_NULL이고_빼고_넣으면_0() throws SQLException {
        long academy = academy("가 학원");
        migrate("27");

        long added = clazz(academy, "가반", "V27AAAA4");

        assertThat(sortOrder(added)).isZero();
        assertThatThrownBy(() -> exec("update `class` set sort_order = null where id = ?", added))
                .isInstanceOf(SQLException.class);
    }

    private long academy(String name) throws SQLException {
        return insert(
                "insert into academy (name, slug, status) values (?, ?, 'active')",
                name,
                "s" + System.nanoTime() % 1_000_000_000L);
    }

    private long clazz(long academy, String name, String accessCode) throws SQLException {
        return insert(INSERT_CLASS, academy, bookId(), name, accessCode);
    }

    private long bookId() throws SQLException {
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("select id from book order by id limit 1")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private int sortOrder(long classId) throws SQLException {
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("select sort_order from `class` where id = " + classId)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private String updatedAt(long classId) throws SQLException {
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "select date_format(updated_at, '%Y-%m-%d %H:%i:%s') from `class` where id = " + classId)) {
            rs.next();
            return rs.getString(1);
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
