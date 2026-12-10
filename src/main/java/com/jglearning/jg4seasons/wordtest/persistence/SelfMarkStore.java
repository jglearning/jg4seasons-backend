package com.jglearning.jg4seasons.wordtest.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 스스로 채점 칸별 표시와 저장 이력(ADR 0052). 칸 행은 제출 때 만들고(wrong NULL = 표시 전) 이후 값만 바꾼다 — 지우고 다시 넣지 않는다. 부르는 쪽이 제출 주인을
 * 먼저 확인하고 트랜잭션을 연다
 */
@Component
public class SelfMarkStore {

    private final NamedParameterJdbcTemplate jdbc;

    public SelfMarkStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 칸 하나. wrong null = 아직 표시 전 */
    public record MarkRow(long itemId, Boolean wrong) {}

    /** 그 제출의 칸 전부(문항 id 순) */
    public List<MarkRow> marks(long submissionId) {
        return jdbc.query(
                "select item_id, wrong from word_test_self_mark where submission_id = :submission order by item_id",
                Map.of("submission", submissionId),
                (rs, i) -> new MarkRow(rs.getLong("item_id"), rs.getObject("wrong", Boolean.class)));
    }

    /** 제출의 칸 행을 문항마다 하나씩, 표시 전(NULL)으로 */
    public void createBlank(long submissionId, List<Long> itemIds, Instant now) {
        LocalDateTime at = LocalDateTime.ofInstant(now.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
        MapSqlParameterSource[] rows = itemIds.stream()
                .map(item -> new MapSqlParameterSource()
                        .addValue("submission", submissionId)
                        .addValue("item", item)
                        .addValue("at", at))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate(
                "insert into word_test_self_mark (submission_id, item_id, created_at, updated_at)"
                        + " values (:submission, :item, :at, :at)",
                rows);
    }
}
