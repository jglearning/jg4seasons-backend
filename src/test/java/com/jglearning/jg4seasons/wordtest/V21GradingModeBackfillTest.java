package com.jglearning.jg4seasons.wordtest;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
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
 * V21(ADR 0052)은 기존 제출 행을 {@code ai}로 채운다. 앱 DB는 이미 최신이라 같은 컨테이너에 빈 DB를 따로 만들어 V20까지 올리고 → 제출 행을 넣고 →
 * V21을 적용해 본다(DB 생성은 root로, UsageAccountTest와 같음)
 */
@IntegrationTest
class V21GradingModeBackfillTest {

    static final String DB = "v21_backfill";

    @Autowired
    MySQLContainer mysql;

    @BeforeEach
    void createDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
            st.execute("create database " + DB + " character set utf8mb4 collate utf8mb4_0900_ai_ci");
        }
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        try (Connection root = root("");
                Statement st = root.createStatement()) {
            st.execute("drop database if exists " + DB);
        }
    }

    @Test
    void 기존_제출_행은_ai로_채워지고_칸은_기본값_없는_필수다() throws SQLException {
        migrate("20");
        try (Connection c = root(DB);
                Statement st = c.createStatement()) {
            // 외래 키 대상(학생·회차)은 이 확인과 무관해 만들지 않는다
            st.execute("set foreign_key_checks = 0");
            st.execute("insert into word_test_submission (client_submission_id, student_id, lesson_id, section,"
                    + " attempt_no, image_key, status, total) values ('c1', 1, 1, 'B', 1, 'k', 'graded', 29)");
        }

        migrate("21");

        try (Connection c = root(DB);
                Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("select grading_mode from word_test_submission")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("ai");
            }
            try (ResultSet rs = st.executeQuery("select is_nullable, column_default from information_schema.columns"
                    + " where table_schema = '" + DB + "' and table_name = 'word_test_submission'"
                    + " and column_name = 'grading_mode'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("NO");
                assertThat(rs.getString(2)).isNull();
            }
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
