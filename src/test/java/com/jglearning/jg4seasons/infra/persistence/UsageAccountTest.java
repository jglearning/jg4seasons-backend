package com.jglearning.jg4seasons.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 수집 전용 계정(ADR 0041)은 집계용 뷰 2개만 읽는다. 뷰는 DEFINER 권한으로 표를 읽으므로 이 계정에는 표 권한이 없어야 한다 — 계정이 유출되어도 학생 표는 열리지 않는다.
 * 운영 계정 생성은 #107. 여기서는 같은 권한을 테스트 DB에 만들어 확인한다(계정 생성은 root로).
 */
@IntegrationTest
class UsageAccountTest {

    static final String USER = "jg4s_usage_test";

    /** MySQL 권한 오류: 표에 대한 명령이 거부됨 */
    static final int TABLE_ACCESS_DENIED = 1142;

    @Autowired
    MySQLContainer mysql;

    String password;

    @BeforeEach
    void createAccount() throws SQLException {
        password = UUID.randomUUID().toString();
        String db = mysql.getDatabaseName();
        try (Connection root = DriverManager.getConnection(mysql.getJdbcUrl(), "root", mysql.getPassword());
                Statement st = root.createStatement()) {
            st.execute("drop user if exists '" + USER + "'@'%'");
            st.execute("create user '" + USER + "'@'%' identified by '" + password + "'");
            st.execute("grant select on `" + db + "`.usage_today to '" + USER + "'@'%'");
            st.execute("grant select on `" + db + "`.usage_daily_latest to '" + USER + "'@'%'");
        }
    }

    @AfterEach
    void dropAccount() throws SQLException {
        try (Connection root = DriverManager.getConnection(mysql.getJdbcUrl(), "root", mysql.getPassword());
                Statement st = root.createStatement()) {
            st.execute("drop user if exists '" + USER + "'@'%'");
        }
    }

    private Connection usage() throws SQLException {
        return DriverManager.getConnection(mysql.getJdbcUrl(), USER, password);
    }

    @Test
    void 전용_계정은_뷰_2개를_읽는다() throws SQLException {
        try (Connection c = usage();
                Statement st = c.createStatement()) {
            for (String view : new String[] {"usage_today", "usage_daily_latest"}) {
                try (ResultSet rs = st.executeQuery("select count(*) from " + view)) {
                    assertThat(rs.next()).as(view).isTrue();
                }
            }
        }
    }

    @Test
    void 전용_계정은_표를_읽거나_쓰지_못한다() throws SQLException {
        String[] denied = {
            "select name from `user` limit 1",
            "select id from listening_segment limit 1",
            "select academy_id from usage_daily limit 1",
            "delete from academy where id = -1",
            "insert into usage_daily (academy_id, usage_date, listened_students, listened_tracks, completed_lessons)"
                    + " values (-1, '2026-12-01', 0, 0, 0)",
        };
        try (Connection c = usage();
                Statement st = c.createStatement()) {
            for (String sql : denied) {
                assertThatThrownBy(() -> st.execute(sql))
                        .as(sql)
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(TABLE_ACCESS_DENIED));
            }
        }
    }
}
