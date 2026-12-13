package com.jglearning.jg4seasons.wordtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.mysql.MySQLContainer;

/**
 * V22(ADR 0053)는 답안 CHECK에 meaning_unmatched를 더한다. 운영 DB에는 AI 답안(읽을 수 없음 포함)과 스스로 채점 표시가 이미 있으므로, 같은 컨테이너의 빈 DB를 V21까지
 * 올리고 → 두 방식의 행을 넣고 → V22를 적용해 기존 행이 그대로인지 본다(V21GradingModeBackfillTest와 같은 방식)
 */
@IntegrationTest
class V22MeaningUnmatchedTest {

    static final String DB = "v22_meaning";

    static final String ANSWERS = "select submission_id, item_id, recognized_text, unsure_reason, result"
            + " from word_test_answer order by id";
    static final String SELF_MARKS = "select submission_id, item_id, wrong from word_test_self_mark order by id";
    static final String SUBMISSIONS = "select id, grading_mode, status, score from word_test_submission order by id";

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
    void 기존_AI_답안과_스스로_채점_표시는_그대로이고_새_이유는_unclear로만_저장된다() throws SQLException {
        migrate("21");
        try (Connection c = root(DB);
                Statement st = c.createStatement()) {
            // 외래 키 대상(학생·회차·문항)은 이 확인과 무관해 만들지 않는다
            st.execute("set foreign_key_checks = 0");
            st.execute("insert into word_test_submission (id, client_submission_id, student_id, lesson_id, section,"
                    + " attempt_no, image_key, status, grading_mode, score, total)"
                    + " values (1, 'c-ai', 1, 1, 'A', 1, 'k1', 'graded', 'ai', 1, 3),"
                    + " (2, 'c-self', 1, 1, 'A', 2, 'k2', 'graded', 'self', 1, 2)");
            st.execute("insert into word_test_answer (submission_id, item_id, recognized_text, unsure_reason, result)"
                    + " values (1, 11, '푸른돌', null, 'correct'),"
                    + " (1, 12, null, 'unreadable', 'unclear'),"
                    + " (1, 13, '붉은돌', null, 'wrong')");
            st.execute("insert into word_test_self_mark (submission_id, item_id, wrong)"
                    + " values (2, 11, false), (2, 12, true)");
        }
        List<List<String>> answersBefore = rows(ANSWERS);
        List<List<String>> marksBefore = rows(SELF_MARKS);
        List<List<String>> submissionsBefore = rows(SUBMISSIONS);

        migrate("22");

        assertThat(rows(ANSWERS)).isEqualTo(answersBefore);
        assertThat(rows(SELF_MARKS)).isEqualTo(marksBefore);
        assertThat(rows(SUBMISSIONS)).isEqualTo(submissionsBefore);
        try (Connection c = root(DB);
                Statement st = c.createStatement()) {
            st.execute("set foreign_key_checks = 0");
            st.execute("insert into word_test_answer (submission_id, item_id, recognized_text, unsure_reason, result)"
                    + " values (1, 14, '하늘돌', 'meaning_unmatched', 'unclear')");
            assertThatThrownBy(
                            () -> st.execute(
                                    "insert into word_test_answer (submission_id, item_id,"
                                            + " recognized_text, unsure_reason, result) values (1, 15, '바다돌', 'meaning_unmatched', 'wrong')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_word_test_answer_meaning_unmatched");
        }
    }

    private List<List<String>> rows(String sql) throws SQLException {
        List<List<String>> out = new ArrayList<>();
        try (Connection c = root(DB);
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<String> row = new ArrayList<>(columns);
                for (int i = 1; i <= columns; i++) {
                    row.add(rs.getString(i));
                }
                out.add(row);
            }
        }
        assertThat(out).isNotEmpty();
        return out;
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
