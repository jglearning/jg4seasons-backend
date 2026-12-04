package com.jglearning.jg4seasons.usage;

import com.jglearning.jg4seasons.academy.api.AcademyOpening;
import com.jglearning.jg4seasons.academy.api.AcademyRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 일별 사용량 저장(ADR 0041): 학원마다 최근 31일 중 빠진 날을 오래된 날부터 저장한다. 저장한 값은 바꾸지 않는다.
 *
 * <p>트랜잭션 없음 — 행마다 바로 커밋되어, 중간에 실패해도 앞에서 저장한 날은 남는다. 앱 두 개가 동시에 돌아도 (학원, 날짜) 기본 키가 한 행만 남기고, 나중 앱은 그 날을
 * 저장 수에 세지 않는다. 한 학원에서 실패하면 그 학원의 남은 날은 다음 실행으로 미루고 다른 학원은 계속한다. 날짜는 한국 날짜 고정(학원 타임존 반영 안 함).
 */
@Component
public class UsageDailyJob {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static final Logger log = LoggerFactory.getLogger(UsageDailyJob.class);

    private final Clock clock;
    private final Supplier<List<AcademyOpening>> openings;
    private final UsageDayCounter counter;
    private final DailyRows rows;

    @Autowired
    UsageDailyJob(Clock clock, AcademyRegistry academies, UsageDayCounter counter, DailyRows rows) {
        this(clock, academies::openings, counter, rows);
    }

    UsageDailyJob(Clock clock, Supplier<List<AcademyOpening>> openings, UsageDayCounter counter, DailyRows rows) {
        this.clock = clock;
        this.openings = openings;
        this.counter = counter;
        this.rows = rows;
    }

    /** 한 번 돈다. 반환: 이번에 새로 저장한 행 수 */
    public int runOnce() {
        long offset = rows.dbUtcOffsetSeconds();
        if (offset != 0) {
            log.error("일별 사용량 저장 중단: DB 세션 시간대가 UTC가 아님 offsetSeconds={}", offset);
            return 0;
        }
        long started = System.nanoTime(); // 걸린 시간만 잰다(시각이 아니라 Clock 대상 아님)
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        LocalDate yesterday = today.minusDays(1);
        List<AcademyOpening> academies = openings.get();
        int inserted = 0;
        int existing = 0;
        int failedAcademies = 0;
        for (AcademyOpening academy : academies) {
            // 학원 하나의 처리 전체를 감싼다 — 저장한 날 조회에서 실패해도 다음 학원은 계속. 날짜를 정하기 전에 실패하면 date=null
            LocalDate day = null;
            try {
                LocalDate createdOn = LocalDate.ofInstant(academy.createdAt(), SEOUL);
                List<LocalDate> days = UsageDays.toSave(
                        today, createdOn, rows.savedDates(academy.id(), UsageDays.windowStart(today), yesterday));
                for (LocalDate next : days) {
                    day = next;
                    UsageCounts counts = counter.count(academy.id(), day, day.equals(yesterday));
                    if (rows.insertIfAbsent(academy.id(), day, counts)) {
                        inserted++;
                    } else {
                        existing++;
                    }
                }
            } catch (RuntimeException e) {
                failedAcademies++;
                log.error("일별 사용량 저장 실패, 이 학원은 다음 실행에서 이어감 academyId={} date={}", academy.id(), day, e);
                if (UsageDays.windowStart(today).equals(day)) {
                    // 창 첫날은 내일이면 저장 대상에서 빠져 다시 채우지 않는다. 최신 날짜 알림에도 잡히지 않는 구멍이라 따로 남긴다
                    log.warn("일별 사용량: 내일이면 31일 창 밖으로 빠지는 날을 저장하지 못함 academyId={} date={}", academy.id(), day);
                }
            }
        }
        // 저장할 것이 없어도 남긴다 — 줄이 없으면 예약이 돌지 않은 것. existing이 매번 크면 저장한 날 조회가 어긋난 것
        log.info(
                "일별 사용량 실행 academies={} inserted={} existing={} failedAcademies={} ms={}",
                academies.size(),
                inserted,
                existing,
                failedAcademies,
                (System.nanoTime() - started) / 1_000_000);
        return inserted;
    }
}
