package com.jglearning.jg4seasons.content.persistence;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** 시험지 문항 읽기(콘텐츠 표, 테넌트 무관) */
@Component
public class WordTestItemStore {

    private final NamedParameterJdbcTemplate jdbc;

    public WordTestItemStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * lock이면 문항·허용 답 행을 FOR SHARE로 읽는다(트랜잭션 안에서). 그 전에 회차 행부터 FOR SHARE — import가 회차 행 → 문항 순으로 잠그므로 같은 순서로 맞춘다.
     * 문항을 먼저 잡고 뒤에서 회차를 참조하는 INSERT(제출 외래 키)로 회차를 기다리면 import와 교착
     */
    public List<WordTestItem> items(long lessonId, String section, boolean lock) {
        String suffix = lock ? " for share" : "";
        Map<String, Object> params = Map.of("lesson", lessonId, "section", section);
        if (lock) {
            jdbc.queryForList("select id from lesson where id = :lesson for share", params, Long.class);
        }
        Map<Long, List<String>> accepted = new HashMap<>();
        jdbc.query(
                "select a.item_id, a.text from word_test_accepted_answer a join word_test_item i on i.id = a.item_id"
                        + " where i.lesson_id = :lesson and i.section = :section order by a.id" + suffix,
                params,
                rs -> {
                    accepted.computeIfAbsent(rs.getLong("item_id"), k -> new ArrayList<>())
                            .add(rs.getString("text"));
                });
        return jdbc.query(
                "select id, no, prompt, answer, hint from word_test_item where lesson_id = :lesson and section = :section"
                        + " order by no" + suffix,
                params,
                (rs, i) -> new WordTestItem(
                        rs.getLong("id"),
                        rs.getInt("no"),
                        rs.getString("prompt"),
                        rs.getString("answer"),
                        rs.getString("hint"),
                        accepted.getOrDefault(rs.getLong("id"), List.of())));
    }

    /** 문항이 하나라도 있는 회차(입력은 비어 있지 않아야 한다 — in () 문법 오류) */
    public Set<Long> lessonsWithItems(Collection<Long> lessonIds) {
        return Set.copyOf(jdbc.queryForList(
                "select distinct lesson_id from word_test_item where lesson_id in (:lessons)",
                Map.of("lessons", lessonIds),
                Long.class));
    }

    /** 그 영역 문항이 하나라도 있는 회차(입력은 비어 있지 않아야 한다 — in () 문법 오류) */
    public Set<Long> lessonsWithItems(Collection<Long> lessonIds, String section) {
        return Set.copyOf(jdbc.queryForList(
                "select distinct lesson_id from word_test_item where lesson_id in (:lessons) and section = :section",
                Map.of("lessons", lessonIds, "section", section),
                Long.class));
    }

    public int count(long lessonId, String section) {
        Integer count = jdbc.queryForObject(
                "select count(*) from word_test_item where lesson_id = :lesson and section = :section",
                Map.of("lesson", lessonId, "section", section),
                Integer.class);
        return count == null ? 0 : count;
    }
}
