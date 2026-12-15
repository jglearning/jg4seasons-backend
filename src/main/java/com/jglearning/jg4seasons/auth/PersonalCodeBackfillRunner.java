package com.jglearning.jg4seasons.auth;

import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * 개인 코드 암호문 일회성 작업 실행(ADR 0054). 모드 하나를 돌리고 결과(건수와 학생 id — 평문 코드 없음)를 로그로 남긴 뒤 앱을 끝낸다. 종료 코드: fill은 되찾지
 * 못한 행이 있으면 1, verify는 암호문 없음·어긋남이 있으면 1, rewrap은 건너뛴 행이 있으면 1. 운영 절차는 내부 문서(personal-code-backfill).
 */
class PersonalCodeBackfillRunner implements ApplicationRunner {

    enum Mode {
        FILL,
        VERIFY,
        REWRAP
    }

    private static final Logger log = LoggerFactory.getLogger(PersonalCodeBackfillRunner.class);

    private final PersonalCodeBackfill backfill;
    private final Mode mode;
    private final IntConsumer exit;

    PersonalCodeBackfillRunner(PersonalCodeBackfill backfill, Mode mode, IntConsumer exit) {
        this.backfill = backfill;
        this.mode = mode;
        this.exit = exit;
    }

    @Override
    public void run(ApplicationArguments args) {
        exit.accept(runMode());
    }

    /** 종료 코드 */
    int runMode() {
        return switch (mode) {
            case FILL -> {
                PersonalCodeBackfill.FillResult r = backfill.fill();
                log.info(
                        "personal code backfill fill: checked={} filled={} changedMeanwhile={} unresolved={} unreadable={}",
                        r.checked(),
                        r.filled(),
                        r.changedMeanwhile(),
                        r.unresolvedUserIds().size(),
                        r.unreadable());
                if (r.keySuspect() > 0) {
                    // 잘못된 키로 돌리면 풀리지 않는 행을 그 키로 다시 채우고도 정상처럼 끝난다. 숫자로 먼저 알린다
                    log.warn(
                            "personal code backfill fill: {} rows were TAMPERED or UNKNOWN_KEY_VERSION - check personal code key settings first",
                            r.keySuspect());
                }
                if (!r.unresolvedUserIds().isEmpty()) {
                    log.warn("personal code backfill fill: unresolved userIds={}", r.unresolvedUserIds());
                }
                yield r.unresolvedUserIds().isEmpty() ? 0 : 1;
            }
            case VERIFY -> {
                PersonalCodeBackfill.VerifyResult r = backfill.verify();
                log.info(
                        "personal code backfill verify: total={} missing={} mismatched={} notActiveVersion={}",
                        r.total(),
                        r.missingUserIds().size(),
                        r.mismatchedUserIds().size(),
                        r.notActiveVersion());
                if (!r.ok()) {
                    log.warn(
                            "personal code backfill verify: missing userIds={} mismatched userIds={}",
                            r.missingUserIds(),
                            r.mismatchedUserIds());
                }
                yield r.ok() ? 0 : 1;
            }
            case REWRAP -> {
                PersonalCodeBackfill.RewrapResult r = backfill.rewrap();
                log.info(
                        "personal code backfill rewrap: rewrapped={} changedMeanwhile={} skipped={}",
                        r.rewrapped(),
                        r.changedMeanwhile(),
                        r.skippedUserIds().size());
                if (!r.skippedUserIds().isEmpty()) {
                    log.warn("personal code backfill rewrap: skipped userIds={}", r.skippedUserIds());
                }
                yield r.skippedUserIds().isEmpty() ? 0 : 1;
            }
        };
    }
}
