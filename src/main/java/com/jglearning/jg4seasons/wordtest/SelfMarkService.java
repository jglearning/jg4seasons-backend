package com.jglearning.jg4seasons.wordtest;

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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스스로 채점(ADR 0052)·정답만 보기(0055): 정답 조회와 틀린 번호 저장. 본인 제출만(아니면 404), 채점 방식은 학원의 지금 설정이 아니라 제출 행으로 판단. 정답은 self·view
 * 제출에서 열리고(ai면 409), 표시 저장은 self만(그 밖 409). self의 문항은 제출 때 만든 칸 행의 것만 — 제출 뒤 import로 추가된 문항은 이 제출에 없다. view는 칸이 없어
 * 지금 문항
 */
@Service
public class SelfMarkService {

    private final WordTestAccess access;
    private final SubmissionStore submissions;
    private final SelfMarkStore marks;
    private final SelfMarkResults results;
    private final WordTestItems items;
    private final SubmissionPhotos photos;
    private final Clock clock;

    SelfMarkService(
            WordTestAccess access,
            SubmissionStore submissions,
            SelfMarkStore marks,
            SelfMarkResults results,
            WordTestItems items,
            SubmissionPhotos photos,
            Clock clock) {
        this.access = access;
        this.submissions = submissions;
        this.marks = marks;
        this.results = results;
        this.items = items;
        this.photos = photos;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AnswerKeyResponse answerKey(long academyId, long studentId, long submissionId) {
        access.requireStudentEnabled(academyId, studentId);
        SubmissionRow row = requireAnswerOpen(submissions
                .findOwned(submissionId, studentId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "제출을 찾을 수 없어요")));
        List<AnswerKeyResponse.Item> key = answerItems(row).stream()
                .map(item -> new AnswerKeyResponse.Item(
                        item.no(), item.prompt(), item.answer(), item.accepted(), item.hint()))
                .toList();
        // 서명은 본인·방식 확인을 지난 행에만 — 남의 제출 id로 사진 주소가 만들어지지 않는다
        return new AnswerKeyResponse(row.id(), row.section(), key, photos.viewUrlOf(row));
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
        SelfMarkResults.Cells checked = results.cells(row);
        List<MarkRow> cells = checked.rows();
        Map<Integer, Long> itemIdByNo =
                results.items(checked).stream().collect(Collectors.toMap(WordTestItem::no, WordTestItem::id));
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

    /**
     * self는 제출 때 만든 칸의 문항(뒤에 추가된 문항 없음). view는 칸이 없어 그 회차·영역의 지금 문항 — 제출 뒤 import로 바뀌면 total과 개수가 다를 수 있고, 모두
     * 지워졌으면 빈 목록(ADR 0055)
     */
    private List<WordTestItem> answerItems(SubmissionRow row) {
        return switch (row.gradingMode()) {
            case SELF -> results.items(results.cells(row));
            case VIEW -> items.of(row.lessonId(), row.section().dbValue());
            case AI -> throw new IllegalStateException("AI 채점 제출은 정답 조회에 오지 않는다: 제출 " + row.id());
        };
    }

    /** 표시 전(NULL) 칸이 하나라도 있으면 첫 저장이라 다르다고 본다 */
    private static boolean sameAsSaved(List<MarkRow> cells, Set<Long> wrong) {
        return cells.stream().allMatch(cell -> cell.wrong() != null && cell.wrong() == wrong.contains(cell.itemId()));
    }

    /** 표시를 고칠 수 있는가. 고칠 기한은 아직 정하지 않아 늘 통과 — 기한이 정해지면 여기만 고친다(ADR 0052) */
    private static void requireEditable(SubmissionRow row) {
        Objects.requireNonNull(row);
    }

    /**
     * 정답이 열리는 제출인가(ADR 0055): self는 {@link #requireSelf}와 같고, view는 submitted만(어긋나면 IllegalStateException — DB CHECK도 막는다),
     * ai는 409. 표시 저장은 이 검사가 아니라 requireSelf만 — view 제출은 표시를 저장하지 않는다
     */
    static SubmissionRow requireAnswerOpen(SubmissionRow row) {
        return switch (row.gradingMode()) {
            case SELF -> requireSelf(row);
            case VIEW -> {
                if (row.status() != SubmissionStatus.SUBMITTED) {
                    throw new IllegalStateException(
                            "정답만 보기 제출의 상태가 submitted가 아니다: 제출 " + row.id() + " " + row.status());
                }
                yield row;
            }
            case AI -> throw new ApiException(WordTestErrorCode.NOT_SELF_GRADING, "스스로 채점하는 제출이 아니에요");
        };
    }

    /**
     * self 제출이 아니면 409. self인데 confirming·graded가 아니면 버그로 보고 IllegalStateException(500·ERROR 로그, ADR 0052). DB CHECK도 같은 조합을
     * 막는다
     */
    static SubmissionRow requireSelf(SubmissionRow row) {
        // switch 식(문이 아님)이라 방식 값을 더하면 컴파일 오류
        boolean self = switch (row.gradingMode()) {
            case SELF -> true;
            case AI, VIEW -> false;
        };
        if (!self) {
            throw new ApiException(WordTestErrorCode.NOT_SELF_GRADING, "스스로 채점하는 제출이 아니에요");
        }
        boolean expected = switch (row.status()) {
            case CONFIRMING, GRADED -> true;
            case PENDING, GRADING, REJECTED, FAILED, SUBMITTED -> false;
        };
        if (!expected) {
            throw new IllegalStateException(
                    "스스로 채점 제출의 상태가 confirming·graded가 아니다: 제출 " + row.id() + " " + row.status());
        }
        return row;
    }
}
