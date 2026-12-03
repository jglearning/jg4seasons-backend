package com.jglearning.jg4seasons.listening.persistence;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 일별 사용량의 하루 값(ADR 0041). 청취 표에는 academy_id가 없어 학원 범위는 studentIds로만 정해진다(호출자가 auth가 만든 묶음에서 꺼낸 값). 시각은 UTC
 * LocalDateTime으로 비교한다. listening_segment는 읽기만 한다(ADR-06).
 */
@Component
public class UsageDayStore {

    private final NamedParameterJdbcTemplate jdbc;

    public UsageDayStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 세션 last_seen_at 여유. flush는 last_seen_at을 앱 시각으로 고친 뒤 구간을 넣고(created_at = DB 시각), last_seen_at은 줄지 않는다. 그 사이 자정을
     * 넘거나 앱 시계가 DB보다 늦어도 놓치지 않도록 그날 시작보다 이만큼 앞선 세션까지 본다
     */
    static final Duration LAST_SEEN_MARGIN = Duration.ofHours(1);

    /**
     * 그날 저장된 구간이 있는 학생 수와 학생·음원 쌍의 수. 세션 조건(created_at &lt; to, last_seen_at ≥ from − 여유)은 결과를 바꾸지 않고 지난 세션의 구간 조회를
     * 줄인다(365일 시험에서 학원·하루 약 5초 → 1~2초, 실험 2026-12-04-usage-perf)
     */
    public Listened listened(Collection<Long> studentIds, Instant from, Instant to) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "select count(distinct s.student_id), count(distinct s.student_id, s.track_id)"
                        + " from listening_session s"
                        + " join listening_segment g on g.listening_session_id = s.id"
                        + " where s.student_id in (:ids) and s.created_at < :to and s.last_seen_at >= :seenFrom"
                        + " and g.created_at >= :from and g.created_at < :to",
                params(studentIds, from, to)
                        .addValue("seenFrom", LocalDateTime.ofInstant(from.minus(LAST_SEEN_MARGIN), ZoneOffset.UTC)),
                (rs, row) -> new Listened(rs.getInt(1), rs.getInt(2))));
    }

    /** 들은 학생 수와 학생·음원 쌍의 수 */
    public record Listened(int students, int tracks) {}

    /** 처음 완료한 시각이 그날인 학생·회차 쌍의 수 */
    public int completedLessons(Collection<Long> studentIds, Instant from, Instant to) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "select count(*) from lesson_progress"
                        + " where student_id in (:ids) and completed_at >= :from and completed_at < :to",
                params(studentIds, from, to),
                Integer.class));
    }

    private static MapSqlParameterSource params(Collection<Long> studentIds, Instant from, Instant to) {
        return new MapSqlParameterSource("ids", studentIds)
                .addValue("from", LocalDateTime.ofInstant(from, ZoneOffset.UTC))
                .addValue("to", LocalDateTime.ofInstant(to, ZoneOffset.UTC));
    }
}
