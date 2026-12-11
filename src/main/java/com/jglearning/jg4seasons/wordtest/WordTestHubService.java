package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import com.jglearning.jg4seasons.wordtest.web.dto.WordTestHubResponse;
import java.util.Arrays;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 단어시험 허브(ADR 0052): 회차의 영역 A~D마다 그 학생의 가장 최근 제출 하나로 상태를 정한다({@link HubState}). 회차 검사·기능 꺼짐은 최근 제출 조회와 같다. 문항이 없는
 * 영역은 제출이 남아 있어도 unavailable이고 나머지 칸은 모두 null. score·total은 done일 때만
 */
@Service
@Transactional(readOnly = true)
public class WordTestHubService {

    private static final Logger log = LoggerFactory.getLogger(WordTestHubService.class);

    private final WordTestAccess access;
    private final WordTestItems items;
    private final SubmissionStore submissions;

    WordTestHubService(WordTestAccess access, WordTestItems items, SubmissionStore submissions) {
        this.access = access;
        this.items = items;
        this.submissions = submissions;
    }

    public WordTestHubResponse hub(long academyId, long studentId, String lessonCode) {
        WordTestAccess.LessonRef lesson = access.requireOpenLesson(academyId, studentId, lessonCode);
        return new WordTestHubResponse(Arrays.stream(Section.values())
                .map(section -> section(studentId, lesson.lessonId(), section))
                .toList());
    }

    private WordTestHubResponse.Section section(long studentId, long lessonId, Section section) {
        if (items.count(lessonId, section.dbValue()) == 0) {
            return new WordTestHubResponse.Section(
                    section.dbValue(), HubState.UNAVAILABLE.value(), null, null, null, null);
        }
        Optional<SubmissionRow> latest = submissions.latest(studentId, lessonId, section);
        if (latest.isEmpty()) {
            return new WordTestHubResponse.Section(
                    section.dbValue(), HubState.NOT_STARTED.value(), null, null, null, null);
        }
        SubmissionRow row = latest.get();
        if (!HubState.expected(row.gradingMode(), row.status())) {
            log.error(
                    "허브 상태 표에 없는 조합: 제출 {} 방식 {} 상태 {}",
                    row.id(),
                    row.gradingMode().value(),
                    row.status().dbValue());
        }
        HubState state = HubState.of(true, row.gradingMode(), row.status());
        if (state == HubState.DONE && row.score() == null) {
            // graded면 점수가 있다(채점·표시 저장이 함께 쓴다, DB CHECK는 없음) — 표에 없는 조합과 같이 그 영역만 다시 찍기로(#127 리뷰 2)
            log.error(
                    "허브에서 점수 없는 채점 끝 제출: 제출 {} 방식 {}",
                    row.id(),
                    row.gradingMode().value());
            state = HubState.RETAKE;
        }
        boolean done = state == HubState.DONE;
        return new WordTestHubResponse.Section(
                section.dbValue(),
                state.value(),
                row.gradingMode().value(),
                row.id(),
                done ? row.score() : null,
                done ? row.total() : null);
    }
}
