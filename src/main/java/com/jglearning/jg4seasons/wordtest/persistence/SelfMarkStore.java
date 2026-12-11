package com.jglearning.jg4seasons.wordtest.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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

    /** 칸 값을 고친다: wrongItemIds에 든 문항은 true, 나머지는 false(표시 전 NULL이 남지 않음). 행은 지우지 않는다. 고친 칸 수(그 제출의 칸 전부) */
    public int update(long submissionId, Set<Long> wrongItemIds, Instant now) {
        MapSqlParameterSource params =
                new MapSqlParameterSource().addValue("submission", submissionId).addValue("at", utc(now));
        if (wrongItemIds.isEmpty()) {
            return jdbc.update(
                    "update word_test_self_mark set wrong = false, updated_at = :at where submission_id = :submission",
                    params);
        }
        return jdbc.update(
                "update word_test_self_mark set wrong = (item_id in (:wrong)), updated_at = :at"
                        + " where submission_id = :submission",
                params.addValue("wrong", wrongItemIds));
    }

    /** 저장 한 번 = 이력 한 행. 번호는 오름차순으로 */
    public void appendHistory(long submissionId, List<Integer> wrongNos, long userId, Instant now) {
        String json = wrongNos.stream().sorted().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
        jdbc.update(
                "insert into word_test_self_mark_history (submission_id, wrong_nos, user_id, created_at, updated_at)"
                        + " values (:submission, cast(:json as json), :user, :at, :at)",
                new MapSqlParameterSource()
                        .addValue("submission", submissionId)
                        .addValue("json", json)
                        .addValue("user", userId)
                        .addValue("at", utc(now)));
    }

    /** 그 제출의 저장 횟수(이력 행 수) */
    public int historyCount(long submissionId) {
        Integer count = jdbc.queryForObject(
                "select count(*) from word_test_self_mark_history where submission_id = :submission",
                Map.of("submission", submissionId),
                Integer.class);
        return count == null ? 0 : count;
    }

    private static LocalDateTime utc(Instant now) {
        return LocalDateTime.ofInstant(now.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    }

    /** 제출의 칸 행을 문항마다 하나씩, 표시 전(NULL)으로 */
    public void createBlank(long submissionId, List<Long> itemIds, Instant now) {
        LocalDateTime at = utc(now);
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
