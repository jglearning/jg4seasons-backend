package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import java.util.Locale;

/**
 * 허브 영역 상태(ADR 0052 허브 표 + 0055 정답만 보기). 기준은 그 영역의 가장 최근 제출 하나. 응답 값은 소문자 밑줄. 표에 없는 조합(self의
 * pending·grading·failed·rejected·submitted, ai의 confirming·submitted, view의 submitted 밖 전부)은 {@link #expected}가 false — 호출자가
 * ERROR 로그를 남기고, 상태는 그 영역만 대체 값(self·view → retake, ai → grading)으로 준다. 허브는 네 영역을 한 화면에 보여서 한 칸 때문에 전체를 500으로
 * 만들지 않는다
 */
enum HubState {
    /** 그 영역에 문항이 없음. 제출이 남아 있어도 이것이 먼저 */
    UNAVAILABLE,
    NOT_STARTED,
    /** self 제출을 아직 표시하지 않음 */
    AWAITING_MARK,
    GRADING,
    DONE,
    RETAKE,
    /** 정답만 보기 제출을 냄(점수 없음). 완료 집계는 화면이 정한다(ADR 0055) */
    SUBMITTED;

    String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** mode·status가 null이면 제출 없음 */
    static HubState of(boolean hasItems, WordTestGrading mode, SubmissionStatus status) {
        if (!hasItems) {
            return UNAVAILABLE;
        }
        if (mode == null || status == null) {
            return NOT_STARTED;
        }
        return switch (mode) {
            case SELF ->
                switch (status) {
                    case CONFIRMING -> AWAITING_MARK;
                    case GRADED -> DONE;
                    case PENDING, GRADING, FAILED, REJECTED, SUBMITTED -> RETAKE;
                };
            case AI ->
                switch (status) {
                    case PENDING, GRADING, CONFIRMING, SUBMITTED -> GRADING;
                    case GRADED -> DONE;
                    case FAILED, REJECTED -> RETAKE;
                };
            case VIEW ->
                switch (status) {
                    case SUBMITTED -> SUBMITTED;
                    case PENDING, GRADING, CONFIRMING, GRADED, FAILED, REJECTED -> RETAKE;
                };
        };
    }

    /** ADR 표에 있는 조합인가. false면 데이터가 어긋난 것 */
    static boolean expected(WordTestGrading mode, SubmissionStatus status) {
        return switch (mode) {
            case SELF -> status == SubmissionStatus.CONFIRMING || status == SubmissionStatus.GRADED;
            // 부정형(!=)으로 쓰면 새 상태가 조용히 "정상"이 된다 — 빠짐없는 switch로
            case AI ->
                switch (status) {
                    case PENDING, GRADING, GRADED, FAILED, REJECTED -> true;
                    case CONFIRMING, SUBMITTED -> false;
                };
            case VIEW -> status == SubmissionStatus.SUBMITTED;
        };
    }
}
