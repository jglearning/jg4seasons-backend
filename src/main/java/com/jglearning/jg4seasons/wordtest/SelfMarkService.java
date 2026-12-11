package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore.MarkRow;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import com.jglearning.jg4seasons.wordtest.web.dto.AnswerKeyResponse;
import com.jglearning.jg4seasons.wordtest.web.dto.SelfMarksResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스스로 채점(ADR 0052): 정답 조회와 틀린 번호 저장. 본인 제출만(아니면 404), 채점 방식은 학원의 지금 설정이 아니라 제출 행으로 판단(self가 아니면 409). 문항은 제출 때
 * 만든 칸 행의 것만 — 제출 뒤 import로 추가된 문항은 이 제출에 없다
 */
@Service
public class SelfMarkService {

    private final WordTestAccess access;
    private final SubmissionStore submissions;
    private final SelfMarkStore marks;
    private final WordTestItems items;
    private final Clock clock;

    SelfMarkService(
            WordTestAccess access, SubmissionStore submissions, SelfMarkStore marks, WordTestItems items, Clock clock) {
        this.access = access;
        this.submissions = submissions;
        this.marks = marks;
        this.items = items;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AnswerKeyResponse answerKey(long academyId, long studentId, long submissionId) {
        access.requireStudentEnabled(academyId, studentId);
        SubmissionRow row = requireSelf(submissions
                .findOwned(submissionId, studentId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "제출을 찾을 수 없어요")));
        List<AnswerKeyResponse.Item> key = itemsOf(row, cellsOf(row)).stream()
                .map(item -> new AnswerKeyResponse.Item(
                        item.no(), item.prompt(), item.answer(), item.accepted(), item.hint()))
                .toList();
        return new AnswerKeyResponse(row.id(), row.section(), key);
    }

    /**
     * 틀린 번호 목록을 그 제출의 표시 전체로 저장한다. 첫 저장(표시 전 칸이 남음)은 목록이 비어도 늘 변경 — 전부 맞음으로 저장하고 graded. 이미 같은 표시면 이력 없이 지금 점수만.
     * 바뀌면 칸 갱신·이력 한 행·점수를 한 트랜잭션으로(graded_at은 첫 저장 시각 그대로).
     *
     * <p>READ COMMITTED: 제출 행 잠금을 기다린 두 번째 요청이 앞 요청이 커밋한 칸을 읽어야 "같음"으로 끝난다. REPEATABLE READ면 첫 SELECT의 스냅숏(칸 NULL)을
     * 읽어 이력이 두 행 생긴다. 멱등 키는 없다 — 같은 목록 재전송이 그 자체로 멱등
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SelfMarksResponse save(long academyId, long studentId, long submissionId, List<Integer> wrongNos) {
        access.requireStudentEnabled(academyId, studentId);
        SubmissionRow row = requireSelf(submissions
                .lockOwned(submissionId, studentId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "제출을 찾을 수 없어요")));
        requireEditable(row);
        List<MarkRow> cells = cellsOf(row);
        Map<Integer, Long> itemIdByNo =
                itemsOf(row, cells).stream().collect(Collectors.toMap(WordTestItem::no, WordTestItem::id));
        Set<Long> wrong = new HashSet<>();
        for (Integer no : wrongNos) {
            Long itemId = itemIdByNo.get(no);
            if (itemId == null) {
                throw ApiException.validation("wrongNos", "이 시험지에 없는 번호예요");
            }
            if (!wrong.add(itemId)) {
                throw ApiException.validation("wrongNos", "같은 번호가 두 번 들어 있어요");
            }
        }
        SelfMarksResponse response = new SelfMarksResponse(cells.size() - wrong.size(), cells.size());
        if (sameAsSaved(cells, wrong)) {
            return response;
        }
        Instant now = clock.instant();
        int updated = marks.update(row.id(), wrong, now);
        if (updated != cells.size()) {
            throw new IllegalStateException(
                    "표시 칸 갱신 수가 칸 수와 다르다: 제출 " + row.id() + " 칸 " + cells.size() + " 갱신 " + updated);
        }
        marks.appendHistory(row.id(), wrongNos, studentId, now);
        submissions.markSelfGraded(row.id(), row.status(), response.score(), now);
        return response;
    }

    /** 그 제출의 칸. 칸이 없거나 total과 다르면 제출 때 만든 칸이 어긋난 것 — 조용히 0점·빈 정답을 주지 않고 버그로 */
    private List<MarkRow> cellsOf(SubmissionRow row) {
        List<MarkRow> cells = marks.marks(row.id());
        if (cells.isEmpty() || cells.size() != row.total()) {
            throw new IllegalStateException(
                    "표시 칸 수가 문항 수와 다르다: 제출 " + row.id() + " 칸 " + cells.size() + " total " + row.total());
        }
        return cells;
    }

    /** 표시 전(NULL) 칸이 하나라도 있으면 첫 저장이라 다르다고 본다 */
    private static boolean sameAsSaved(List<MarkRow> cells, Set<Long> wrong) {
        return cells.stream().allMatch(cell -> cell.wrong() != null && cell.wrong() == wrong.contains(cell.itemId()));
    }

    /** 표시를 고칠 수 있는가. 고칠 기한은 아직 정하지 않아 늘 통과 — 기한이 정해지면 여기만 고친다(ADR 0052) */
    private static void requireEditable(SubmissionRow row) {
        Objects.requireNonNull(row);
    }

    /** 그 제출의 칸에 해당하는 문항, 번호 순 */
    private List<WordTestItem> itemsOf(SubmissionRow row, List<MarkRow> cells) {
        Map<Long, WordTestItem> byId = items.of(row.lessonId(), row.section().dbValue()).stream()
                .collect(Collectors.toMap(WordTestItem::id, Function.identity()));
        return cells.stream()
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

    /**
     * self 제출이 아니면 409. self인데 confirming·graded가 아니면 버그로 보고 IllegalStateException(500·ERROR 로그, ADR 0052). DB CHECK도 같은 조합을
     * 막는다
     */
    static SubmissionRow requireSelf(SubmissionRow row) {
        if (row.gradingMode() != WordTestGrading.SELF) {
            throw new ApiException(WordTestErrorCode.NOT_SELF_GRADING, "스스로 채점하는 제출이 아니에요");
        }
        if (row.status() != SubmissionStatus.CONFIRMING && row.status() != SubmissionStatus.GRADED) {
            throw new IllegalStateException(
                    "스스로 채점 제출의 상태가 confirming·graded가 아니다: 제출 " + row.id() + " " + row.status());
        }
        return row;
    }
}
