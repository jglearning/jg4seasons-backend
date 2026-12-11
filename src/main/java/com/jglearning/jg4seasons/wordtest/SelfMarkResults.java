package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore.MarkRow;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 스스로 채점 제출의 칸과 문항(ADR 0052). 정답 조회·표시 저장·결과 조회(학생·교사)가 같은 규칙을 쓴다: 칸은 제출 때 만든 행이 전부이고, 칸이 없거나 total과 다르거나 칸의 문항이
 * 콘텐츠에 없으면 버그로 보고 IllegalStateException — 조용히 적게 보여 주지 않는다
 */
@Component
class SelfMarkResults {

    /** 문항 하나의 학생 표시 결과 */
    record Cell(int no, String prompt, boolean wrong, String answer) {}

    /**
     * 칸 수를 검사한 그 제출의 칸. {@link #cells}만 만든다 — 칸을 store에서 바로 읽어 {@link #items}에 넘기면 빠진 칸이 조용히 적은 문항으로 나가므로 타입으로
     * 막는다(#127 리뷰 8)
     */
    static final class Cells {
        private final SubmissionRow row;
        private final List<MarkRow> rows;

        private Cells(SubmissionRow row, List<MarkRow> rows) {
            this.row = row;
            this.rows = List.copyOf(rows);
        }

        SubmissionRow row() {
            return row;
        }

        List<MarkRow> rows() {
            return rows;
        }
    }

    private final SelfMarkStore marks;
    private final WordTestItems items;

    SelfMarkResults(SelfMarkStore marks, WordTestItems items) {
        this.marks = marks;
        this.items = items;
    }

    /** 그 제출의 칸. 칸이 없거나 total과 다르면 제출 때 만든 칸이 어긋난 것 */
    Cells cells(SubmissionRow row) {
        List<MarkRow> cells = marks.marks(row.id());
        if (cells.isEmpty() || cells.size() != row.total()) {
            throw new IllegalStateException(
                    "표시 칸 수가 문항 수와 다르다: 제출 " + row.id() + " 칸 " + cells.size() + " total " + row.total());
        }
        return new Cells(row, cells);
    }

    /** 그 칸들의 문항, 번호 순 */
    List<WordTestItem> items(Cells checked) {
        SubmissionRow row = checked.row();
        Map<Long, WordTestItem> byId = items.of(row.lessonId(), row.section().dbValue()).stream()
                .collect(Collectors.toMap(WordTestItem::id, Function.identity()));
        return checked.rows().stream()
                .map(cell -> {
                    WordTestItem item = byId.get(cell.itemId());
                    if (item == null) {
                        // import가 표시 있는 문항 삭제를 거부한다 — 오면 버그
                        throw new IllegalStateException("표시 칸의 문항이 없다: 제출 " + row.id() + " 문항 " + cell.itemId());
                    }
                    return item;
                })
                .sorted(Comparator.comparingInt(WordTestItem::no))
                .toList();
    }

    /** 표시를 마친(graded) 제출의 문항별 결과, 번호 순. 표시 전 칸이 남아 있으면 graded와 어긋난 것 */
    List<Cell> results(SubmissionRow row) {
        Cells checked = cells(row);
        Map<Long, Boolean> wrongById = checked.rows().stream().collect(Collectors.toMap(MarkRow::itemId, cell -> {
            if (cell.wrong() == null) {
                throw new IllegalStateException("표시를 마친 제출에 표시 전 칸이 있다: 제출 " + row.id() + " 문항 " + cell.itemId());
            }
            return cell.wrong();
        }));
        return items(checked).stream()
                .map(item -> new Cell(item.no(), item.prompt(), wrongById.get(item.id()), item.answer()))
                .toList();
    }
}
