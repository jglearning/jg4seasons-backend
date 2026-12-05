package com.jglearning.jg4seasons.content.importer;

import com.jglearning.jg4seasons.content.api.LessonContent.TimeRange;
import java.util.ArrayList;
import java.util.List;

/**
 * 문장 파일 길이, 지문 음원 길이와 앞뒤 여백으로 문장 시각을 계산한다(ADR 0027, 여백은 0046).
 *
 * <p>지문 음원은 앞 여백 + 문장 파일을 같은 간격으로 이어 붙인 것 + 뒤 여백으로 본다. 간격 = (지문 길이 − 앞 여백 − 뒤 여백 − 문장 길이 합) ÷ (문장 수 − 1),
 * 문장 i의 시작 = 앞 여백 + 앞 문장 길이 합 + i × 간격. 반올림 오차가 쌓이지 않게 누적값을 실수로 계산하고, 마지막 문장의 끝은 지문 길이 − 뒤 여백으로 맞춘다. 여백이 둘
 * 다 0이면 0027의 값과 같다.
 */
public final class PassageTimings {

    /** 여백을 뺀 간격은 약 0.74초(0046 측정). 이보다 훨씬 크면 문장 파일과 지문 음원이 맞지 않는 것으로 본다 */
    static final int MAX_GAP_MS = 3000;

    /** 앞뒤 여백은 약 0.4초(0046 측정). 측정 스크립트는 더 좁게(200~700ms) 막고, 여기는 manifest를 손으로 고친 경우를 막는다 */
    static final int MAX_MARGIN_MS = 1000;

    private PassageTimings() {}

    public static List<TimeRange> of(List<Integer> sentenceMs, int passageMs, int leadMs, int tailMs) {
        if (leadMs < 0 || leadMs > MAX_MARGIN_MS || tailMs < 0 || tailMs > MAX_MARGIN_MS) {
            throw new IllegalArgumentException("앞뒤 여백이 0~" + MAX_MARGIN_MS + "ms 밖이다: " + leadMs + ", " + tailMs);
        }
        if (sentenceMs.isEmpty()) {
            throw new IllegalArgumentException("문장이 없다");
        }
        long sum = 0;
        for (int ms : sentenceMs) {
            if (ms <= 0) {
                throw new IllegalArgumentException("문장 길이는 0보다 커야 한다: " + ms);
            }
            sum += ms;
        }
        int n = sentenceMs.size();
        int lastEnd = passageMs - tailMs;
        if (n == 1) {
            if (leadMs + sum != lastEnd) {
                throw new IllegalArgumentException("문장이 하나면 앞 여백 + 문장 길이 + 뒤 여백이 지문 길이와 같아야 한다: " + leadMs + " + " + sum
                        + " + " + tailMs + " != " + passageMs);
            }
            return List.of(new TimeRange(leadMs, lastEnd));
        }
        double gap = (double) (lastEnd - leadMs - sum) / (n - 1);
        if (gap < 0 || gap > MAX_GAP_MS) {
            throw new IllegalArgumentException("문장 사이 간격이 0~" + MAX_GAP_MS + "ms 밖이다: " + gap);
        }
        List<TimeRange> timings = new ArrayList<>(n);
        long before = leadMs;
        for (int i = 0; i < n; i++) {
            int start = (int) Math.round(before + i * gap);
            before += sentenceMs.get(i);
            int end = i == n - 1 ? lastEnd : (int) Math.round(before + i * gap);
            timings.add(new TimeRange(start, end));
        }
        return List.copyOf(timings);
    }
}
