package com.jglearning.jg4seasons.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 저장할 날: [max(오늘 − 31일, 학원 생성일), 어제] 중 아직 저장하지 않은 날, 오름차순(ADR 0041) */
class UsageDaysTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 4);
    static final LocalDate LONG_AGO = LocalDate.of(2025, 1, 1);

    @Test
    void 최근_31일_창은_오늘_31일_전부터_어제까지() {
        assertThat(UsageDays.toSave(TODAY, LONG_AGO, Set.of()))
                .hasSize(31)
                .startsWith(LocalDate.of(2026, 11, 3))
                .endsWith(LocalDate.of(2026, 12, 3))
                .isSorted();
    }

    @Test
    void 창_시작은_오늘_31일_전이고_저장할_날의_첫날과_같다() {
        assertThat(UsageDays.windowStart(TODAY)).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(UsageDays.toSave(TODAY, LONG_AGO, Set.of())).first().isEqualTo(UsageDays.windowStart(TODAY));
    }

    @Test
    void 생성일이_창_안이면_생성일부터() {
        assertThat(UsageDays.toSave(TODAY, LocalDate.of(2026, 12, 1), Set.of()))
                .containsExactly(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 3));
    }

    @Test
    void 오늘_만든_학원은_저장할_날이_없다() {
        assertThat(UsageDays.toSave(TODAY, TODAY, Set.of())).isEmpty();
    }

    @Test
    void 생성일이_오늘보다_뒤여도_빈_목록() {
        assertThat(UsageDays.toSave(TODAY, TODAY.plusDays(3), Set.of())).isEmpty();
    }

    @Test
    void 저장한_날은_빼고_가운데_빠진_날은_넣는다() {
        LocalDate from = LocalDate.of(2026, 11, 28);
        Set<LocalDate> saved = Set.of(
                LocalDate.of(2026, 11, 28),
                LocalDate.of(2026, 11, 29),
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 3));

        assertThat(UsageDays.toSave(TODAY, from, saved))
                .containsExactly(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 2));
    }

    @Test
    void 창_밖의_저장_날짜는_영향이_없다() {
        assertThat(UsageDays.toSave(TODAY, LONG_AGO, Set.of(LocalDate.of(2026, 11, 2), TODAY)))
                .hasSize(31);
    }
}
