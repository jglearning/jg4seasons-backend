package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import com.jglearning.jg4seasons.content.api.LessonCatalog;
import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.wordtest.api.WordTestResults;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import com.jglearning.jg4seasons.wordtest.persistence.AnswerStore;
import com.jglearning.jg4seasons.wordtest.persistence.AnswerStore.AnswerRow;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 교사 조회용 결과(WordTestResults). 학생 조회(SubmissionQueryService)와 달리 unclear 문항에도 정답, 사진 서명 주소 포함 */
@Service
@Transactional(readOnly = true)
class WordTestResultsService implements WordTestResults {

    private static final Logger log = LoggerFactory.getLogger(WordTestResultsService.class);

    private final WordTestAccess access;
    private final SubmissionStore submissions;
    private final AnswerStore answers;
    private final WordTestItems items;
    private final LessonCatalog catalog;
    private final SubmissionPhotos photos;
    private final SelfMarkResults selfMarks;
    private final SelfMarkStore selfMarkStore;

    WordTestResultsService(
            WordTestAccess access,
            SubmissionStore submissions,
            AnswerStore answers,
            WordTestItems items,
            LessonCatalog catalog,
            SubmissionPhotos photos,
            SelfMarkResults selfMarks,
            SelfMarkStore selfMarkStore) {
        this.access = access;
        this.submissions = submissions;
        this.answers = answers;
        this.items = items;
        this.catalog = catalog;
        this.photos = photos;
        this.selfMarks = selfMarks;
        this.selfMarkStore = selfMarkStore;
    }

    @Override
    public void requireEnabled(long academyId) {
        access.requireEnabled(academyId);
    }

    @Override
    public void requireClassEnabled(long academyId, long classId) {
        access.requireClassEnabled(academyId, classId);
    }

    @Override
    public boolean hasItems(long lessonId, String section) {
        return items.count(lessonId, Section.fromDb(section).dbValue()) > 0;
    }

    @Override
    public Map<Long, Summary> latestOf(AcademyStudents students, long lessonId, String section) {
        Map<Long, Summary> latest = new LinkedHashMap<>();
        // 학생 순, 시도 번호 큰 것부터 — 학생마다 첫 행이 마지막 시도
        for (SubmissionRow row : submissions.latestAmong(students.ids(), lessonId, Section.fromDb(section))) {
            latest.putIfAbsent(row.studentId(), summary(row));
        }
        return latest;
    }

    @Override
    public Map<Long, Map<Long, Summary>> latestOf(
            AcademyStudents students, Collection<Long> lessonIds, String section) {
        Map<Long, Map<Long, Summary>> latest = new HashMap<>();
        for (SubmissionRow row : submissions.latestAmong(students.ids(), lessonIds, Section.fromDb(section))) {
            latest.computeIfAbsent(row.studentId(), id -> new HashMap<>()).put(row.lessonId(), summary(row));
        }
        return latest;
    }

    @Override
    public Set<Long> lessonsWithItems(Collection<Long> lessonIds, String section) {
        return items.lessonsWithItems(lessonIds, Section.fromDb(section).dbValue());
    }

    @Override
    public Optional<Detail> detailOf(AcademyStudents students, long submissionId) {
        return submissions.findAmong(submissionId, students.ids()).map(this::detail);
    }

    private static Summary summary(SubmissionRow row) {
        boolean graded = row.status().isGraded();
        return new Summary(
                row.id(),
                row.status().dbValue(),
                row.gradingMode().value(),
                graded ? row.score() : null,
                row.total(),
                row.attemptNo(),
                row.submittedAt(),
                row.status() == SubmissionStatus.CONFIRMING);
    }

    private Detail detail(SubmissionRow row) {
        boolean graded = row.status().isGraded();
        String code = catalog.codeOf(row.lessonId())
                .orElseThrow(() -> new IllegalStateException("제출의 회차를 찾을 수 없다: " + row.lessonId()));
        return new Detail(
                row.id(),
                row.studentId(),
                code,
                row.section().dbValue(),
                row.attemptNo(),
                row.status().dbValue(),
                row.gradingMode().value(),
                graded ? row.score() : null,
                row.total(),
                row.submittedAt(),
                graded ? row.gradedAt() : null,
                graded ? itemsOf(row) : null,
                photos.viewUrlOf(row),
                markEditCount(row));
    }

    /**
     * 저장 이력 수 − 1(첫 저장은 고친 것이 아님). 스스로 채점이 아니거나 표시 전(graded가 아님)이면 null. graded인데 이력이 없으면 첫 저장이 이력을 같은 트랜잭션에서
     * 쓴다는 규칙이 깨진 것 — "표시 전" null로 숨기지 않고 버그로(#127 리뷰 3)
     */
    private Integer markEditCount(SubmissionRow row) {
        boolean marked = switch (row.gradingMode()) {
            case SELF -> row.status().isGraded();
            case AI, VIEW -> false;
        };
        if (!marked) {
            return null;
        }
        int saves = selfMarkStore.historyCount(row.id());
        if (saves == 0) {
            throw new IllegalStateException("표시를 마친 제출에 저장 이력이 없다: 제출 " + row.id());
        }
        return saves - 1;
    }

    /**
     * 번호 순. 스스로 채점 제출은 학생 표시에서(방식은 제출 행으로). AI 제출은 답안이 없는 문항은 뺀다(채점이 모든 문항에 답안을 만든다) — 답안 수 불일치 WARN은 AI 제출만
     */
    private List<Item> itemsOf(SubmissionRow row) {
        return switch (row.gradingMode()) {
            case SELF -> selfItemsOf(row);
            case AI -> aiItemsOf(row);
            // 정답만 보기는 graded가 되지 않아 여기 오지 않는다(DB CHECK view_status)
            case VIEW -> throw new IllegalStateException("정답만 보기 제출에는 칸별 결과가 없다: 제출 " + row.id());
        };
    }

    private List<Item> selfItemsOf(SubmissionRow row) {
        return selfMarks.results(row).stream()
                .map(cell -> new Item(
                        cell.no(),
                        cell.prompt(),
                        ResultView.written(null),
                        ResultView.self(cell.wrong()),
                        cell.answer()))
                .toList();
    }

    private List<Item> aiItemsOf(SubmissionRow row) {
        Map<Long, AnswerRow> byItem =
                answers.answers(row.id()).stream().collect(Collectors.toMap(AnswerRow::itemId, Function.identity()));
        List<Item> result = new ArrayList<>();
        int skipped = 0;
        for (WordTestItem item : items.of(row.lessonId(), row.section().dbValue())) {
            AnswerRow answer = byItem.get(item.id());
            if (answer == null) {
                skipped++;
                continue;
            }
            result.add(new Item(
                    item.no(),
                    item.prompt(),
                    ResultView.written(answer.recognizedText()),
                    answer.result().dbValue(),
                    item.answer()));
        }
        if (skipped > 0 || result.size() != row.total()) {
            // 채점이 모든 문항에 답안을 만든다 — 다르면 채점 중단·채점 뒤 문항 import. 화면은 있는 답안만, 원인은 로그로(이름·글자 없이)
            log.warn(
                    "채점된 제출의 답안 수가 문항과 다르다: submission {} lesson {} section {} 문항 {} 답안 {} total {}",
                    row.id(),
                    row.lessonId(),
                    row.section().dbValue(),
                    result.size() + skipped,
                    byItem.size(),
                    row.total());
        }
        return result;
    }
}
