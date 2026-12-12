package com.jglearning.gradingeval.metrics;

import java.util.List;
import java.util.NoSuchElementException;

/**
 * 지표 계산 결과. 집계는 B·C만(합계와 영역별), A·D는 건수만(판정 문제 미해결, ADR 0052).
 *
 * @param scopes 합계("B+C") 다음 영역별("B", "C")
 * @param excluded A·D 영역 건수
 * @param illegible illegible 라벨 칸 수(모든 영역)
 * @param printedHint B·C 중 인쇄된 글자 문항 줄
 * @param misjudgments B·C의 오판정 목록
 */
public record Report(
        List<Scope> scopes,
        List<SectionCount> excluded,
        int illegible,
        PrintedHintLine printedHint,
        List<Misjudgment> misjudgments) {

    public static final String TOTAL = "B+C";

    public Report {
        scopes = List.copyOf(scopes);
        excluded = List.copyOf(excluded);
        misjudgments = List.copyOf(misjudgments);
    }

    public Scope total() {
        return section(TOTAL);
    }

    public Scope section(String name) {
        return scopes.stream()
                .filter(s -> s.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("범위 없음: " + name));
    }

    /** 합계 또는 영역 하나의 지표들 */
    public record Scope(String name, List<Metric> metrics) {

        public Scope {
            metrics = List.copyOf(metrics);
        }

        public Metric metric(String metricName) {
            return metrics.stream()
                    .filter(m -> m.name().equals(metricName))
                    .findFirst()
                    .orElseThrow(() -> new NoSuchElementException("지표 없음: " + metricName));
        }
    }

    /**
     * 인쇄된 글자 문항(B 첫 글자·숙어 낱말별 첫 글자) 줄. 판정 오류가 여기 몰리면 "이어 쓰기" 판정 문제
     *
     * @param cells 집계 대상 칸 수(illegible 제외)
     */
    public record PrintedHintLine(int cells, int readErrors, int judgeErrors) {}
}
