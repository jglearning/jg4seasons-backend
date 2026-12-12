package com.jglearning.jg4seasons.wordtest.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 교사 단어시험 매트릭스(#140)용: 학생 묶음 × 회차 묶음에서 (학생, 회차)마다 그 영역의 마지막 시도 한 행 */
@IntegrationTest
@Transactional
class SubmissionStoreLatestTest {

    @Autowired
    SubmissionStore submissions;

    @Autowired
    JdbcTemplate jdbc;

    long first;
    long second;
    long outsider;
    long lesson1;
    long lesson2;
    long lesson3;

    @BeforeEach
    void setUp() {
        TestData data = new TestData(jdbc);
        long academy = data.academy("마지막 시도 학원");
        first = data.student(academy, "첫 학생");
        second = data.student(academy, "둘째 학생");
        outsider = data.student(academy, "목록 밖 학생");
        lesson1 = data.lessonId("L2-B1-01");
        lesson2 = data.lessonId("L2-B1-02");
        lesson3 = data.lessonId("L2-B1-03");
    }

    @Test
    void 학생_회차마다_그_영역의_가장_큰_시도만() {
        submission(first, lesson1, "B", 1);
        submission(first, lesson1, "B", 2);
        long latest = submission(first, lesson1, "B", 3);
        submission(first, lesson1, "A", 5);
        long onlyOne = submission(first, lesson2, "B", 1);
        // 다른 영역의 같은 시도 번호 — 바깥 section 조건이 없으면 섞인다(#140 리뷰 1)
        submission(first, lesson2, "A", 1);
        // 학생마다 시도 수가 다름 — 서브쿼리가 학생별로 묶지 않으면 회차 최대 3에 밀려 빠진다(#140 리뷰 2)
        long secondOnly = submission(second, lesson1, "B", 1);

        List<SubmissionRow> rows =
                submissions.latestAmong(List.of(first, second), List.of(lesson1, lesson2), Section.B);

        assertThat(rows)
                .extracting(
                        SubmissionRow::id,
                        SubmissionRow::studentId,
                        SubmissionRow::lessonId,
                        SubmissionRow::attemptNo,
                        SubmissionRow::section)
                .containsExactlyInAnyOrder(
                        tuple(latest, first, lesson1, 3, Section.B),
                        tuple(onlyOne, first, lesson2, 1, Section.B),
                        tuple(secondOnly, second, lesson1, 1, Section.B));
    }

    @Test
    void 묶음_밖_학생과_범위_밖_회차는_오지_않는다() {
        long mine = submission(first, lesson1, "B", 1);
        submission(outsider, lesson1, "B", 1);
        submission(first, lesson3, "B", 1);

        assertThat(submissions.latestAmong(List.of(first, second), List.of(lesson1, lesson2), Section.B))
                .extracting(SubmissionRow::id)
                .containsExactly(mine);
    }

    @Test
    void 빈_입력은_빈_목록() {
        submission(first, lesson1, "B", 1);

        assertThat(submissions.latestAmong(List.of(), List.of(lesson1), Section.B))
                .isEmpty();
        assertThat(submissions.latestAmong(List.of(first), List.of(), Section.B))
                .isEmpty();
    }

    private long submission(long student, long lesson, String section, int attempt) {
        jdbc.update(
                "insert into word_test_submission (grading_mode, client_submission_id, student_id, lesson_id, section, attempt_no,"
                        + " image_key, status, total, created_at)"
                        + " values ('ai', ?, ?, ?, ?, ?, 'homework/k.jpg', 'pending', 2, '2026-11-26 03:00:00')",
                UUID.randomUUID().toString(),
                student,
                lesson,
                section,
                attempt);
        return jdbc.queryForObject("select last_insert_id()", Long.class);
    }
}
