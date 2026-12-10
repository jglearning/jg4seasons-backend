package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore.MarkRow;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import com.jglearning.jg4seasons.wordtest.web.dto.AnswerKeyResponse;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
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

    SelfMarkService(WordTestAccess access, SubmissionStore submissions, SelfMarkStore marks, WordTestItems items) {
        this.access = access;
        this.submissions = submissions;
        this.marks = marks;
        this.items = items;
    }

    @Transactional(readOnly = true)
    public AnswerKeyResponse answerKey(long academyId, long studentId, long submissionId) {
        access.requireEnabled(academyId);
        SubmissionRow row = requireSelf(submissions
                .findOwned(submissionId, studentId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "제출을 찾을 수 없어요")));
        List<AnswerKeyResponse.Item> key = itemsOf(row).stream()
                .map(item -> new AnswerKeyResponse.Item(
                        item.no(), item.prompt(), item.answer(), item.accepted(), item.hint()))
                .toList();
        return new AnswerKeyResponse(row.id(), row.section(), key);
    }

    /** 그 제출의 칸에 해당하는 문항, 번호 순 */
    private List<WordTestItem> itemsOf(SubmissionRow row) {
        Set<Long> ids = marks.marks(row.id()).stream().map(MarkRow::itemId).collect(Collectors.toSet());
        return items.of(row.lessonId(), row.section().dbValue()).stream()
                .filter(item -> ids.contains(item.id()))
                .sorted(Comparator.comparingInt(WordTestItem::no))
                .toList();
    }

    private static SubmissionRow requireSelf(SubmissionRow row) {
        if (row.gradingMode() != WordTestGrading.SELF) {
            throw new ApiException(WordTestErrorCode.NOT_SELF_GRADING, "스스로 채점하는 제출이 아니에요");
        }
        return row;
    }
}
