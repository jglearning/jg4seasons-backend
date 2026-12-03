package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.academy.api.AcademyOpening;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 저장 작업의 순서·실패 처리(가짜 구현). 시계 2026-12-04 01:10 KST */
@ExtendWith(OutputCaptureExtension.class)
class UsageDailyJobUnitTest {

    static final Instant NOW = Instant.parse("2026-12-03T16:10:00Z");
    static final LocalDate YESTERDAY = LocalDate.of(2026, 12, 3);

    record Call(long academyId, LocalDate day, boolean withEnrolled) {}

    record Saved(long academyId, LocalDate day, UsageCounts counts) {}

    static final class FakeCounter implements UsageDayCounter {
        final List<Call> calls = new ArrayList<>();
        Call failOn;

        @Override
        public UsageCounts count(long academyId, LocalDate day, boolean withEnrolled) {
            Call call = new Call(academyId, day, withEnrolled);
            calls.add(call);
            if (call.equals(failOn)) {
                throw new IllegalStateException("집계 실패");
            }
            return new UsageCounts(withEnrolled ? 7 : null, 1, 2, 3);
        }
    }

    static final class FakeRows implements DailyRows {
        final List<Saved> saved = new ArrayList<>();
        final Set<String> existing = new HashSet<>();
        long offset;
        boolean hideSaved;
        Long failSavedDatesFor;

        @Override
        public Set<LocalDate> savedDates(long academyId, LocalDate from, LocalDate to) {
            if (Long.valueOf(academyId).equals(failSavedDatesFor)) {
                throw new IllegalStateException("조회 실패");
            }
            Set<LocalDate> dates = new HashSet<>();
            if (hideSaved) {
                return dates;
            }
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (existing.contains(academyId + ":" + d)) {
                    dates.add(d);
                }
            }
            return dates;
        }

        @Override
        public boolean insertIfAbsent(long academyId, LocalDate day, UsageCounts counts) {
            if (!existing.add(academyId + ":" + day)) {
                return false;
            }
            saved.add(new Saved(academyId, day, counts));
            return true;
        }

        @Override
        public long dbUtcOffsetSeconds() {
            return offset;
        }
    }

    final FakeCounter counter = new FakeCounter();
    final FakeRows rows = new FakeRows();

    /** 학원 1: 12/1 생성(한국 12/1 오전) → 12/1·12/2·12/3, 학원 2: 12/2 생성 → 12/2·12/3 */
    final Supplier<List<AcademyOpening>> openings = () -> List.of(
            new AcademyOpening(1, Instant.parse("2026-11-30T23:00:00Z")),
            new AcademyOpening(2, Instant.parse("2026-12-01T23:00:00Z")));

    UsageDailyJob job() {
        return new UsageDailyJob(new MutableClock(NOW), openings, counter, rows);
    }

    @Test
    void 빠진_날을_오래된_날부터_저장하고_어제만_집계_대상_학생_수를_센다() {
        assertThat(job().runOnce()).isEqualTo(5);

        assertThat(rows.saved)
                .extracting(Saved::academyId, Saved::day)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1L, LocalDate.of(2026, 12, 1)),
                        org.assertj.core.groups.Tuple.tuple(1L, LocalDate.of(2026, 12, 2)),
                        org.assertj.core.groups.Tuple.tuple(1L, YESTERDAY),
                        org.assertj.core.groups.Tuple.tuple(2L, LocalDate.of(2026, 12, 2)),
                        org.assertj.core.groups.Tuple.tuple(2L, YESTERDAY));
        assertThat(counter.calls)
                .filteredOn(Call::withEnrolled)
                .extracting(Call::day)
                .containsOnly(YESTERDAY);
        assertThat(rows.saved)
                .filteredOn(s -> s.day().equals(YESTERDAY))
                .extracting(s -> s.counts().enrolledStudents())
                .containsOnly(7);
        assertThat(rows.saved)
                .filteredOn(s -> !s.day().equals(YESTERDAY))
                .extracting(s -> s.counts().enrolledStudents())
                .containsOnlyNulls();
    }

    @Test
    void 두_번째_실행은_저장할_날이_없다() {
        job().runOnce();
        int calls = counter.calls.size();

        assertThat(job().runOnce()).isZero();
        assertThat(counter.calls).hasSize(calls);
    }

    @Test
    void 오래된_학원도_두_번째_실행은_다시_계산하지_않는다() {
        // 창의 첫날까지 저장한 날 조회 범위에 들어야 한다 — 범위가 하루 좁으면 첫날을 매시간 다시 계산
        UsageDailyJob old = new UsageDailyJob(
                new MutableClock(NOW),
                () -> List.of(new AcademyOpening(3, Instant.parse("2025-01-01T00:00:00Z"))),
                counter,
                rows);
        assertThat(old.runOnce()).isEqualTo(UsageDays.WINDOW_DAYS);
        int calls = counter.calls.size();

        assertThat(old.runOnce()).isZero();
        assertThat(counter.calls).hasSize(calls);
    }

    @Test
    void 한_학원의_집계가_실패하면_그_학원만_멈추고_ERROR_한_줄(CapturedOutput output) {
        counter.failOn = new Call(1, LocalDate.of(2026, 12, 2), false);

        assertThat(job().runOnce()).isEqualTo(3);

        assertThat(rows.saved)
                .extracting(Saved::academyId, Saved::day)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1L, LocalDate.of(2026, 12, 1)),
                        org.assertj.core.groups.Tuple.tuple(2L, LocalDate.of(2026, 12, 2)),
                        org.assertj.core.groups.Tuple.tuple(2L, YESTERDAY));
        // 로그 형식은 Spring 컨텍스트가 먼저 떴는지에 따라 달라 문구로 거른다(스택 추적 줄에는 문구가 없다)
        assertThat(output.getOut().lines().filter(l -> l.contains("ERROR") && l.contains("일별 사용량 저장 실패")))
                .singleElement()
                .asString()
                .contains("academyId=1", "date=2026-12-02");
    }

    @Test
    void 저장한_날_조회가_실패해도_다른_학원은_저장한다(CapturedOutput output) {
        rows.failSavedDatesFor = 1L;

        assertThat(job().runOnce()).isEqualTo(2);

        assertThat(rows.saved)
                .extracting(Saved::academyId, Saved::day)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2L, LocalDate.of(2026, 12, 2)),
                        org.assertj.core.groups.Tuple.tuple(2L, YESTERDAY));
        assertThat(output.getOut().lines().filter(l -> l.contains("ERROR") && l.contains("일별 사용량 저장 실패")))
                .singleElement()
                .asString()
                .contains("academyId=1");
    }

    @Test
    void DB_시간대가_UTC가_아니면_아무것도_저장하지_않는다(CapturedOutput output) {
        rows.offset = 9 * 3600;

        assertThat(job().runOnce()).isZero();

        assertThat(rows.saved).isEmpty();
        assertThat(counter.calls).isEmpty();
        assertThat(output.getOut()).contains("ERROR").contains("32400");
    }

    @Test
    void 다른_앱이_먼저_저장한_날은_세지_않는다(CapturedOutput output) {
        // savedDates에는 없었는데 넣을 때 이미 있음 — 다른 앱이 조회와 저장 사이에 넣은 장면
        rows.hideSaved = true;
        rows.existing.add("2:" + YESTERDAY);

        assertThat(job().runOnce()).isEqualTo(4);
        assertThat(rows.saved)
                .extracting(Saved::academyId, Saved::day)
                .doesNotContain(org.assertj.core.groups.Tuple.tuple(2L, YESTERDAY));
        assertThat(summaryLines(output)).singleElement().asString().contains("inserted=4", "existing=1");
    }

    @Test
    void 실행마다_요약_INFO_한_줄을_남긴다_저장할_것이_없어도(CapturedOutput output) {
        job().runOnce();
        job().runOnce();

        assertThat(summaryLines(output))
                .hasSize(2)
                .satisfiesExactly(
                        first -> assertThat(first)
                                .contains("academies=2", "inserted=5", "existing=0", "failedAcademies=0", "ms="),
                        second -> assertThat(second).contains("academies=2", "inserted=0", "existing=0"));
    }

    @Test
    void 실패한_학원_수를_요약에_센다(CapturedOutput output) {
        rows.failSavedDatesFor = 1L;

        job().runOnce();

        assertThat(summaryLines(output)).singleElement().asString().contains("inserted=2", "failedAcademies=1");
    }

    @Test
    void 창_첫날을_저장하지_못하면_내일_빠진다고_WARN(CapturedOutput output) {
        LocalDate first = LocalDate.of(2026, 11, 3);
        counter.failOn = new Call(3, first, false);

        oldAcademyJob().runOnce();

        assertThat(output.getOut().lines().filter(l -> l.contains("WARN") && l.contains("창 밖으로")))
                .singleElement()
                .asString()
                .contains("academyId=3", "date=2026-11-03");
    }

    @Test
    void 창_첫날이_아닌_날에서_실패하면_WARN_없음(CapturedOutput output) {
        counter.failOn = new Call(3, LocalDate.of(2026, 11, 4), false);

        oldAcademyJob().runOnce();

        assertThat(output.getOut()).doesNotContain("창 밖으로");
    }

    UsageDailyJob oldAcademyJob() {
        return new UsageDailyJob(
                new MutableClock(NOW),
                () -> List.of(new AcademyOpening(3, Instant.parse("2025-01-01T00:00:00Z"))),
                counter,
                rows);
    }

    static List<String> summaryLines(CapturedOutput output) {
        return output.getOut()
                .lines()
                .filter(l -> l.contains("INFO") && l.contains("일별 사용량 실행"))
                .toList();
    }
}
