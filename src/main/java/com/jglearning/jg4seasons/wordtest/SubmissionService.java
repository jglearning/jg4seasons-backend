package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.infra.storage.PhotoStorage;
import com.jglearning.jg4seasons.infra.storage.StoredPhoto;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.wordtest.grading.Section;
import com.jglearning.jg4seasons.wordtest.grading.SubmissionStatus;
import com.jglearning.jg4seasons.wordtest.persistence.SelfMarkStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.NewSubmission;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * D-2 제출. 검사 순서: 기능 → 같은 clientSubmissionId(있으면 기존 제출) → 회차·열림 → 문항 정의 → imageKey 경로 → 올라간 사진의 크기·형식 → 하루 3회. 채점 방식은
 * 학원 설정을 제출 행에 복사(ADR 0052): AI는 제출과 채점 작업을, 스스로 채점은 제출(confirming)과 빈 표시 칸을 한 트랜잭션으로. 같은 요청이 동시에 오면 UNIQUE가 하나만 통과시키고 다른 하나는 잠금 읽기로 그 제출을 돌려준다.
 *
 * <p>격리 수준 READ_COMMITTED: 시도 번호가 겹쳐 다시 셀 때 상대가 방금 커밋한 번호가 보여야 한다(REPEATABLE READ면 트랜잭션 첫 읽기의 스냅숏을 다시 읽어
 * 같은 번호로 또 충돌한다). 범위를 FOR UPDATE로 잠그지 않는 것은, 빈 범위의 갭 잠금끼리는 서로 막지 않아 두 INSERT가 교착되기 때문
 */
@Service
public class SubmissionService {

    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final int DAILY_LIMIT = 3;

    /**
     * 새로 만들었으면 created = true(202 — AI 채점은 pending, 스스로 채점은 confirming, 정답만 보기는 submitted), 같은 요청이면 false(200, 그 제출의 지금
     * 상태)
     */
    public record Result(long id, SubmissionStatus status, boolean created) {

        public Result {
            if (created && !canBeNew(status)) {
                throw new IllegalArgumentException("새 제출은 pending·confirming·submitted여야 한다: " + status);
            }
        }

        /** 새로 만든 제출이 가질 수 있는 상태. 값을 더하면 컴파일 오류 — 새 값이 새 제출로 올 수 있는지 여기서 정한다 */
        private static boolean canBeNew(SubmissionStatus status) {
            return switch (status) {
                case PENDING, CONFIRMING, SUBMITTED -> true;
                case GRADING, GRADED, REJECTED, FAILED -> false;
            };
        }

        /** 새 제출의 상태는 방식이 정한다(AI pending, 스스로 채점 confirming, 정답만 보기 submitted) — 부르는 쪽이 상태를 고르지 않게 */
        static Result created(long id, WordTestGrading grading) {
            SubmissionStatus status = switch (grading) {
                case SELF -> SubmissionStatus.CONFIRMING;
                case AI -> SubmissionStatus.PENDING;
                case VIEW -> SubmissionStatus.SUBMITTED;
            };
            return new Result(id, status, true);
        }

        static Result replayed(long id, SubmissionStatus status) {
            return new Result(id, status, false);
        }
    }

    private final WordTestAccess access;
    private final WordTestItems items;
    private final PhotoStorage storage;
    private final SubmissionStore store;
    private final SelfMarkStore selfMarks;
    private final AcademyDirectory academies;
    private final Clock clock;

    SubmissionService(
            WordTestAccess access,
            WordTestItems items,
            PhotoStorage storage,
            SubmissionStore store,
            SelfMarkStore selfMarks,
            AcademyDirectory academies,
            Clock clock) {
        this.access = access;
        this.items = items;
        this.storage = storage;
        this.store = store;
        this.selfMarks = selfMarks;
        this.academies = academies;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result submit(
            long academyId, long studentId, String clientId, String lessonCode, Section section, String imageKey) {
        access.requireStudentEnabled(academyId, studentId);
        Optional<Result> replay = store.findByClientId(clientId).map(row -> replay(row, studentId));
        if (replay.isPresent()) {
            return replay.get();
        }
        long lessonId =
                access.requireOpenLesson(academyId, studentId, lessonCode).lessonId();
        WordTestGrading grading = academies.wordTestGrading(academyId);
        int counted = items.count(lessonId, section.dbValue());
        if (counted == 0) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "이 회차에는 이 영역 시험지가 없어요");
        }
        requireOwnPhoto(academyId, studentId, imageKey);

        // DATETIME은 소수 초를 반올림한다 — 내림해 실제보다 늦은 시각(다음 날)이 되지 않게(기존 저장 관례와 같음)
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        if (store.countSince(studentId, lessonId, section, startOfToday(academyId, now)) >= DAILY_LIMIT) {
            throw new ApiException(CommonErrorCode.DAILY_LIMIT, "이 영역은 하루에 " + DAILY_LIMIT + "번까지 낼 수 있어요");
        }
        List<Long> itemIds = switch (grading) {
            case SELF -> lockedItemIds(lessonId, section);
            case AI, VIEW -> List.of();
        };
        // 정답만 보기의 total은 제출 때 문항 수(기록용). 정답 목록은 조회 때 지금 문항이라 다를 수 있다(ADR 0055)
        int total = switch (grading) {
            case SELF -> itemIds.size();
            case AI, VIEW -> counted;
        };
        return insert(clientId, studentId, lessonId, section, imageKey, total, grading, itemIds, now);
    }

    /**
     * 스스로 채점의 칸 행과 total은 잠금으로 읽은 목록 하나에서(위 count와 그 사이 import로 달라질 수 있다). 회차 → 문항 순 공유 잠금이라 커밋까지 import가 끼지 않고
     * 교착도 없다. 사진 확인(S3) 뒤에 잡아 잠금 시간을 줄인다
     */
    private List<Long> lockedItemIds(long lessonId, Section section) {
        List<Long> ids = items.ofLocked(lessonId, section.dbValue()).stream()
                .map(WordTestItem::id)
                .toList();
        if (ids.isEmpty()) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "이 회차에는 이 영역 시험지가 없어요");
        }
        return ids;
    }

    /**
     * 시도 번호는 마지막 + 1(READ_COMMITTED라 커밋된 최신 값). 다른 요청이 같은 번호를 먼저 가져갔으면 한 번 다시 센다. 같은 client id가 먼저 커밋됐으면 그 제출
     */
    private Result insert(
            String clientId,
            long studentId,
            long lessonId,
            Section section,
            String imageKey,
            int total,
            WordTestGrading grading,
            List<Long> itemIds,
            Instant now) {
        for (int round = 0; ; round++) {
            int attempt = store.maxAttempt(studentId, lessonId, section) + 1;
            NewSubmission submission =
                    new NewSubmission(clientId, studentId, lessonId, section, attempt, imageKey, total);
            try {
                long id = switch (grading) {
                    case SELF -> {
                        // 같은 client id가 겹치면 INSERT에서 걸려 칸 행을 만들지 않는다(칸이 두 벌 생기지 않음)
                        long self = store.insertSelf(submission, now);
                        selfMarks.createBlank(self, itemIds, now);
                        yield self;
                    }
                    case AI -> store.insertWithJob(submission, now);
                    case VIEW -> store.insertView(submission, now);
                };
                return Result.created(id, grading);
            } catch (DuplicateKeyException e) {
                if (SubmissionStore.isClientIdConflict(e)) {
                    return store.lockByClientId(clientId)
                            .map(row -> replay(row, studentId))
                            .orElseThrow(() -> e);
                }
                if (round >= 1) {
                    throw e;
                }
            }
        }
    }

    /** 같은 client id의 제출: 그 학생 것이면 그대로(200), 남의 것이면 400 */
    private static Result replay(SubmissionRow row, long studentId) {
        if (row.studentId() != studentId) {
            throw ApiException.validation("clientSubmissionId", "이미 쓰인 제출 번호예요");
        }
        return Result.replayed(row.id(), row.status());
    }

    /** 내 경로의 키이고, 올라간 사진이 5MB 이하 JPEG·PNG. 키는 학생 id를 담으므로 오류 문구에 넣지 않는다 */
    private void requireOwnPhoto(long academyId, long studentId, String imageKey) {
        if (!ImageKeys.belongsTo(imageKey, academyId, studentId)) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "사진을 다시 올려 주세요");
        }
        StoredPhoto photo = storage.head(imageKey)
                .orElseThrow(() -> new ApiException(WordTestErrorCode.INVALID_IMAGE, "사진이 올라가지 않았어요. 다시 올려 주세요"));
        if (photo.contentLength() <= 0) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "사진이 비어 있어요. 다시 올려 주세요");
        }
        if (photo.contentLength() > MAX_BYTES) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "5MB 이하 사진만 낼 수 있어요");
        }
        if (photo.contentType() == null || !ImageKeys.EXTENSIONS.containsKey(photo.contentType())) {
            throw new ApiException(WordTestErrorCode.INVALID_IMAGE, "JPEG·PNG 사진만 낼 수 있어요");
        }
    }

    /** 학원 타임존 오늘 0시(UTC 시점) */
    private Instant startOfToday(long academyId, Instant now) {
        ZoneId zone = academies.zoneOf(academyId);
        return LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant();
    }
}
