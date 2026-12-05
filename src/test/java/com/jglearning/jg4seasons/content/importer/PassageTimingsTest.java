package com.jglearning.jg4seasons.content.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.content.api.LessonContent.TimeRange;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PassageTimingsTest {

    @Test
    void 문장_사이_간격을_고르게_나눈다() {
        // 간격 (5500 - 4500) / 2 = 500
        assertThat(PassageTimings.of(List.of(1000, 2000, 1500), 5500, 0, 0))
                .containsExactly(new TimeRange(0, 1000), new TimeRange(1500, 3500), new TimeRange(4000, 5500));
    }

    @Test
    void 여백이_0이면_ADR_0027_식과_같은_값() {
        // 0027 식: 시작 = 앞 문장 길이 합 + i × 간격, 마지막 끝 = 지문 길이. 간격 (4001 - 4000) / 3
        assertThat(PassageTimings.of(List.of(1000, 1000, 1000, 1000), 4001, 0, 0))
                .containsExactly(
                        new TimeRange(0, 1000),
                        new TimeRange(1000, 2000),
                        new TimeRange(2001, 3001),
                        new TimeRange(3001, 4001));
    }

    @Test
    void 첫_문장은_lead에서_시작하고_마지막_끝은_길이_빼기_tail() {
        // 간격 (4100 - 400 - 300 - 3000) / 2 = 200
        assertThat(PassageTimings.of(List.of(1000, 1000, 1000), 4100, 400, 300))
                .containsExactly(new TimeRange(400, 1400), new TimeRange(1600, 2600), new TimeRange(2800, 3800));
    }

    @ParameterizedTest
    @CsvSource({
        "'1000,2000,1500', 6200, 400, 300",
        "'1000,1000,1000,1000', 4751, 450, 300",
        "'3123,2456,4011,2877', 15000, 389, 391",
    })
    void 여백과_문장과_간격의_합은_지문_길이(String sentences, int passageMs, int leadMs, int tailMs) {
        List<Integer> sentenceMs =
                List.of(sentences.split(",")).stream().map(Integer::parseInt).toList();

        List<TimeRange> timings = PassageTimings.of(sentenceMs, passageMs, leadMs, tailMs);

        assertThat(timings).hasSize(sentenceMs.size());
        assertThat(timings.getFirst().startMs()).isEqualTo(leadMs);
        assertThat(timings.getLast().endMs() + tailMs).isEqualTo(passageMs);
        for (int i = 1; i < timings.size(); i++) {
            assertThat(timings.get(i).startMs())
                    .isGreaterThanOrEqualTo(timings.get(i - 1).endMs());
        }
        // 문장마다 길이는 문장 파일 길이(반올림 ±1ms) — 여백이 간격에 섞이면 마지막 문장이 줄거나 늘어난다
        for (int i = 0; i < timings.size(); i++) {
            TimeRange t = timings.get(i);
            assertThat(t.endMs() - t.startMs()).isBetween(sentenceMs.get(i) - 1, sentenceMs.get(i) + 1);
        }
    }

    @Test
    void 문장이_하나면_lead_문장_tail의_합이_길이() {
        assertThat(PassageTimings.of(List.of(2000), 2000, 0, 0)).containsExactly(new TimeRange(0, 2000));
        assertThat(PassageTimings.of(List.of(2000), 2700, 400, 300)).containsExactly(new TimeRange(400, 2400));
        assertThatThrownBy(() -> PassageTimings.of(List.of(2000), 2700, 400, 200))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PassageTimings.of(List.of(1900), 2000, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 간격이_음수면_거부() {
        assertThatThrownBy(() -> PassageTimings.of(List.of(3000, 3000), 5000, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 여백을_빼면_간격이_음수면_거부() {
        // 여백이 없으면 간격 500이지만 여백을 빼면 -200
        assertThat(PassageTimings.of(List.of(1000, 1000), 2500, 0, 0)).hasSize(2);
        assertThatThrownBy(() -> PassageTimings.of(List.of(1000, 1000), 2500, 400, 300))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 간격이_3000ms를_넘으면_거부() {
        assertThatThrownBy(() -> PassageTimings.of(List.of(1000, 1000), 5100, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PassageTimings.of(List.of(1000, 1000), 5000, 0, 0))
                .containsExactly(new TimeRange(0, 1000), new TimeRange(4000, 5000));
    }

    @ParameterizedTest
    @CsvSource({"-1, 0", "0, -1", "1001, 0", "0, 1001"})
    void 여백이_0부터_1000ms_밖이면_거부(int leadMs, int tailMs) {
        assertThatThrownBy(() -> PassageTimings.of(List.of(1000, 1000), 5000, leadMs, tailMs))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("여백");
    }

    @Test
    void 여백_경계값_0과_1000은_통과() {
        // 간격 (5000 - 1000 - 1000 - 2000) / 1 = 1000
        assertThat(PassageTimings.of(List.of(1000, 1000), 5000, 1000, 1000))
                .containsExactly(new TimeRange(1000, 2000), new TimeRange(3000, 4000));
        // 간격 (5000 - 0 - 1000 - 2000) / 1 = 2000
        assertThat(PassageTimings.of(List.of(1000, 1000), 5000, 0, 1000))
                .containsExactly(new TimeRange(0, 1000), new TimeRange(3000, 4000));
    }

    @Test
    void 빈_문장_목록은_거부() {
        assertThatThrownBy(() -> PassageTimings.of(List.of(), 1000, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 영ms_문장은_거부() {
        assertThatThrownBy(() -> PassageTimings.of(List.of(1000, 0, 1000), 3000, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
