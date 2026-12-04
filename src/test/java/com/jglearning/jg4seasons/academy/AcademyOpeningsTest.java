package com.jglearning.jg4seasons.academy;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.AcademyOpening;
import com.jglearning.jg4seasons.academy.api.AcademyRegistry;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 일별 사용량 저장(ADR 0041)이 학원마다 저장할 날의 시작을 정하는 목록. 정지된 학원도 포함 */
@IntegrationTest
@Transactional
class AcademyOpeningsTest {

    @Autowired
    AcademyRegistry registry;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 정지된_학원을_포함해_id_순으로_만든_시각을_준다() {
        TestData data = new TestData(jdbc);
        long active = data.academy("열린 학원");
        long suspended = data.academy("정지 학원");
        // DB 칸은 UTC DATETIME: 2026-11-20 16:00 = 한국 11/21 01:00
        jdbc.update("update academy set created_at = ? where id = ?", LocalDateTime.of(2026, 11, 20, 16, 0), active);
        jdbc.update(
                "update academy set created_at = ?, status = 'suspended' where id = ?",
                LocalDateTime.of(2026, 10, 1, 0, 0),
                suspended);

        List<AcademyOpening> openings = registry.openings();

        assertThat(openings).extracting(AcademyOpening::id).isSorted();
        assertThat(openings)
                .contains(
                        new AcademyOpening(active, Instant.parse("2026-11-20T16:00:00Z")),
                        new AcademyOpening(suspended, Instant.parse("2026-10-01T00:00:00Z")));
    }
}
