package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.CorrectedCell;
import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.compare.UnstableCell;
import com.jglearning.gradingeval.metrics.Metric;
import com.jglearning.gradingeval.metrics.Misjudgment;
import com.jglearning.gradingeval.metrics.Report;
import com.jglearning.gradingeval.metrics.SectionCount;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 결과 표(report.md). 숫자는 그대로 보여 주고 해석 문구는 고정 문구만 */
public final class ReportWriter {

    static final String LIMIT_NOTE = "같은 사진의 칸은 서로 독립이 아니라(같은 학생 글씨·같은 사진 품질) 구간이 실제보다 좁다";
    static final String RESIZE_NOTE =
            "1600px보다 큰 사진은 ImageIO로 줄임. 운영 브라우저 축소(resizeImage.ts)와 보간이 달라 운영 입력과 같지 않음. 1600px 이하는 원본 바이트 그대로";

    private ReportWriter() {}

    /**
     * @param previous 이전 실행과의 같은 칸 비교(--compare). 없으면 null
     */
    public static String render(RunResult result, Comparison previous) {
        RunRecord r = result.record();
        Report report = result.report();
        StringBuilder md = new StringBuilder();
        md.append("# 채점 평가 결과: ")
                .append(r.setName())
                .append(" v")
                .append(r.setVersion())
                .append("\n\n");
        if (Purpose.SMOKE.value().equals(r.purpose())) {
            md.append("> 동작 확인용, 기준선 아님\n\n");
        }

        md.append("## 실행 정보\n\n| 항목 | 값 |\n|---|---|\n");
        row(md, "시작(UTC)", r.startedAt());
        row(md, "요청 모델", r.requestedModel());
        row(md, "실제 모델(사진 수)", models(r.modelsByPhotoCount()));
        row(md, "프롬프트 버전", r.promptVersion());
        row(md, "temperature", r.temperature());
        row(md, "effort", r.effort());
        row(md, "사진 축소", r.resize());
        row(md, "영역", String.join(", ", r.sections()));
        row(md, "반복", String.valueOf(r.passes()));
        md.append('\n');

        failureSummary(md, r, result.photos().size());

        md.append("## 지표(B·C)\n\n");
        md.append("통과: 오류율 지표는 95% Wilson 상한 ≤ 목표, 자동 처리 비율은 하한 ≥ 목표\n\n");
        for (Report.Scope scope : report.scopes()) {
            md.append("### ").append(scope.name()).append("\n\n");
            md.append("| 지표 | 분자/분모 | 비율 | 95% 구간 | 목표 | 판정 |\n|---|---|---|---|---|---|\n");
            for (Metric m : scope.metrics()) {
                md.append("| ").append(m.name()).append(" | ");
                if (m.status() == Metric.Status.NOT_MEASURABLE) {
                    md.append("0/0 | - | - | ")
                            .append(target(m))
                            .append(" | ")
                            .append(m.note())
                            .append(" |\n");
                    continue;
                }
                md.append(m.numerator())
                        .append('/')
                        .append(m.denominator())
                        .append(" | ")
                        .append(pct(m.rate()))
                        .append(" | ")
                        .append(pct(m.lower()))
                        .append(" ~ ")
                        .append(pct(m.upper()))
                        .append(" | ")
                        .append(target(m))
                        .append(" | ")
                        .append(status(m.status()))
                        .append(" |\n");
            }
            md.append('\n');
        }
        md.append("- 정확도는 오류율(1 − 정확도)로 표시. 목표 정확도 98% = 오류율 2%\n");
        md.append("- illegible 라벨: ").append(report.illegible()).append("칸(모든 분모에서 제외)\n");
        Report.PrintedHintLine p = report.printedHint();
        md.append("- printed-hint: ")
                .append(p.cells())
                .append("칸, 읽기 오류 ")
                .append(p.readErrors())
                .append(", 판정 오류 ")
                .append(p.judgeErrors())
                .append('\n');
        md.append("- ").append(LIMIT_NOTE).append("\n\n");

        md.append("## A·D: 판정 문제 미해결(ADR 0052), 집계 제외\n\n");
        md.append("| 영역 | 칸 | 자동 판정 | 라벨과 다름 | 맞는 답을 틀림 처리 |\n|---|---|---|---|---|\n");
        for (SectionCount s : report.excluded()) {
            md.append("| ")
                    .append(s.section())
                    .append(" | ")
                    .append(s.cells())
                    .append(" | ")
                    .append(s.automatic())
                    .append(" | ")
                    .append(s.mismatches())
                    .append(" | ")
                    .append(s.correctMarkedWrong())
                    .append(" |\n");
        }
        md.append('\n');

        md.append("## 오판정 목록(B·C)\n\n");
        if (report.misjudgments().isEmpty()) {
            md.append("없음\n\n");
        } else {
            md.append("| 사진 | 영역 | 번호 | 읽은 글자 | 쓴 글자 | 라벨 | 결과 | 종류 |\n|---|---|---|---|---|---|---|---|\n");
            for (Misjudgment m : report.misjudgments()) {
                md.append("| ")
                        .append(m.photo())
                        .append(" | ")
                        .append(m.section())
                        .append(" | ")
                        .append(m.no())
                        .append(" | ")
                        .append(cell(m.read()))
                        .append(" | ")
                        .append(cell(m.written()))
                        .append(" | ")
                        .append(m.label().name().toLowerCase(Locale.ROOT))
                        .append(" | ")
                        .append(m.result().dbValue())
                        .append(" | ")
                        .append(m.kind().name())
                        .append(" |\n");
            }
            md.append('\n');
        }

        md.append("## 사진별\n\n| 사진 | 영역 | 태그 | 칸 | 라벨과 다름 | 읽기 실패 |\n|---|---|---|---|---|---|\n");
        for (PhotoRow photo : result.photos()) {
            md.append("| ")
                    .append(photo.file())
                    .append(" | ")
                    .append(photo.section())
                    .append(" | ")
                    .append(String.join(" ", photo.tags()))
                    .append(" | ")
                    .append(photo.cells())
                    .append(" | ")
                    .append(photo.mismatches())
                    .append(" | ")
                    .append(photo.failure() == null ? "" : photo.failure())
                    .append(" |\n");
        }
        md.append('\n');

        md.append("## 토큰·비용\n\n");
        md.append("- 입력 ")
                .append(r.inputTokens())
                .append(" · 출력 ")
                .append(r.outputTokens())
                .append(" 토큰(모든 반복 합계)\n");
        md.append(String.format(
                Locale.ROOT,
                "- 비용 $%.4f (단가 입력 $%s · 출력 $%s / MTok), 장당 $%.4f(요청 %d장)%n",
                r.costUsd(),
                plain(r.priceInPerMTok()),
                plain(r.priceOutPerMTok()),
                r.costPerPhoto(),
                r.photosRequested()));
        if (r.tokenlessPhotos() > 0) {
            md.append("- 토큰 미집계 사진 ").append(r.tokenlessPhotos()).append("장(비용 과소)\n");
        }
        md.append("- ").append(RESIZE_NOTE).append("\n\n");

        if (result.stability() != null) {
            repeat(md, result);
        }
        if (previous != null) {
            md.append("## 이전 실행과 같은 칸 비교\n\n");
            comparison(md, previous);
        }
        return md.toString();
    }

    /**
     * 반복 실행 절: 실행별 모델·실패, 실행별 B+C 지표와 최소~최대(합산하지 않음), 흔들리는 칸. 대표 지표는 위 1회차 표
     */
    private static void repeat(StringBuilder md, RunResult result) {
        RunRecord r = result.record();
        Stability s = result.stability();
        md.append("## 반복 실행\n\n대표 지표는 1회차. 아래는 실행별 값이며 합산하지 않음\n\n");
        passLine(md, 1, r.modelsByPhotoCount(), r.promptVersion(), r.failedPhotos());
        for (RunRecord.PassRecord pass : r.extraPasses()) {
            passLine(md, pass.pass(), pass.modelsByPhotoCount(), pass.promptVersion(), pass.failedPhotos());
        }
        md.append('\n');

        List<Report> reports = new ArrayList<>();
        reports.add(result.report());
        result.extraPasses().forEach(p -> reports.add(p.report()));
        md.append("### 실행별 지표(").append(Report.TOTAL).append(")\n\n| 지표 |");
        for (int n = 1; n <= reports.size(); n++) {
            md.append(' ').append(n).append("회 |");
        }
        md.append(" 최소 ~ 최대 |\n|---|");
        md.append("---|".repeat(reports.size() + 1)).append('\n');
        for (Metric m : result.report().total().metrics()) {
            md.append("| ").append(m.name()).append(" |");
            List<Double> rates = new ArrayList<>();
            for (Report report : reports) {
                Metric same = report.total().metrics().stream()
                        .filter(x -> x.name().equals(m.name()))
                        .findFirst()
                        .orElseThrow();
                if (same.status() == Metric.Status.NOT_MEASURABLE) {
                    md.append(" - |");
                } else {
                    rates.add(same.rate());
                    // 회차마다 읽기 실패 사진이 달라 분모가 다를 수 있음. 적은 사진으로 낸 비율이 같은 조건 값처럼 보이지 않게
                    md.append(' ')
                            .append(pct(same.rate()))
                            .append(" (")
                            .append(same.numerator())
                            .append('/')
                            .append(same.denominator())
                            .append(") |");
                }
            }
            if (rates.isEmpty()) {
                md.append(" - |\n");
            } else {
                md.append(' ')
                        .append(pct(Collections.min(rates)))
                        .append(" ~ ")
                        .append(pct(Collections.max(rates)))
                        .append(" |\n");
            }
        }
        md.append('\n');

        md.append("### 흔들리는 칸\n\n");
        if (!s.excludedPhotos().isEmpty()) {
            md.append("- 흔들림 계산에서 뺀 사진: ")
                    .append(String.join(", ", new TreeSet<>(s.excludedPhotos())))
                    .append('\n');
        }
        if (s.comparedCells() == 0) {
            // 뺀 사진이 없으면 원인은 읽기 실패가 아니라 평가셋(B·C 칸이 없거나 모두 illegible)
            md.append(
                    s.excludedPhotos().isEmpty()
                            ? "- 흔들림: 비교할 칸 없음(평가셋에 비교 대상 B·C 칸 없음, illegible 제외)\n\n"
                            : "- 흔들림: 비교할 칸 없음(모든 실행에서 읽기에 성공한 B·C 사진 없음)\n\n");
            return;
        }
        md.append("- 흔들리는 칸 ")
                .append(s.unstable().size())
                .append('/')
                .append(s.comparedCells())
                .append('(')
                .append(s.passes())
                .append("회 실행, 결과 또는 읽은 글자가 하나라도 다름)\n");
        md.append("- 1회차 오판정 ")
                .append(s.firstMisjudged())
                .append("건 중 흔들리는 칸 ")
                .append(s.firstMisjudgedUnstable())
                .append("건 · 매번 같은 칸 ")
                .append(s.firstMisjudgedStable())
                .append("건\n");
        md.append("- 흔들리는 칸을 unsure로 보내면: 걸러지는 1회차 오판정 ")
                .append(s.firstMisjudgedUnstable())
                .append("건 · 자동 처리에서 빠지는 1회차 맞은 칸 ")
                .append(s.firstCorrectUnstable());
        // 1회차 unclear, blank·illegible 라벨 칸처럼 오판정도 맞은 칸도 아닌 흔들리는 칸
        int other = s.unstable().size() - s.firstMisjudgedUnstable() - s.firstCorrectUnstable();
        if (other > 0) {
            md.append("건 · 그 밖 ").append(other);
        }
        md.append("건\n");
        if (s.unstable().isEmpty()) {
            md.append('\n');
            return;
        }
        md.append("\n| 사진 | 영역 | 번호 | 쓴 글자 | 읽은 글자(1회")
                .append(s.passes() > 1 ? "~" + s.passes() + "회" : "")
                .append(") | 결과 | 구분 |\n|---|---|---|---|---|---|---|\n");
        for (UnstableCell c : s.unstable()) {
            md.append("| ")
                    .append(cell(c.photo()))
                    .append(" | ")
                    .append(c.section())
                    .append(" | ")
                    .append(c.no())
                    .append(" | ")
                    .append(cell(c.written()))
                    .append(" | ")
                    .append(c.reads().stream()
                            .map(read -> read == null ? "-" : cell(read))
                            .collect(Collectors.joining(" / ")))
                    .append(" | ")
                    .append(c.results().stream().map(AnswerResult::dbValue).collect(Collectors.joining(" / ")))
                    .append(" | ")
                    .append(stabilityKind(c, s.passes()))
                    .append(" |\n");
        }
        md.append('\n');
    }

    private static void passLine(
            StringBuilder md, int pass, Map<String, Integer> models, String prompt, Map<String, String> failed) {
        md.append("- ")
                .append(pass)
                .append("회차: 응답 모델 ")
                .append(models(models))
                .append(" · 프롬프트 ")
                .append(prompt)
                .append(" · 읽기 실패 ")
                .append(failed.size())
                .append("장");
        if (!failed.isEmpty()) {
            md.append('(').append(kinds(failed)).append(')');
        }
        md.append('\n');
    }

    private static String stabilityKind(UnstableCell c, int passes) {
        if (c.misjudgedPasses() == passes) {
            return "매번 틀림";
        }
        return c.misjudgedPasses() > 0 ? "일부만 틀림" : "틀림 없음";
    }

    /** 사진별 표 맨 아래만 보면 일부 사진만으로 낸 지표를 놓침. 실패한 사진일수록 읽기 어려운 사진일 수 있어 지표 앞에 둠 */
    private static void failureSummary(StringBuilder md, RunRecord r, int photoCount) {
        if (r.failedPhotos().isEmpty()) {
            md.append("- 읽기 실패 사진 0/").append(photoCount).append("장\n\n");
            return;
        }
        md.append("- 읽기 실패 사진 ")
                .append(r.failedPhotos().size())
                .append('/')
                .append(photoCount)
                .append("장(지표에서 뺌): ")
                .append(kinds(r.failedPhotos()))
                .append('\n');
        md.append("> 일부 사진만으로 계산한 지표. 실패한 사진은 읽기 어려운 사진일 수 있어 지표가 실제보다 좋게 나올 수 있음\n\n");
    }

    /** 실패 종류별 건수(이름순): "REFUSED 1, TIMEOUT 2" */
    private static String kinds(Map<String, String> failedPhotos) {
        Map<String, Long> byKind = new TreeMap<>(
                failedPhotos.values().stream().collect(Collectors.groupingBy(kind -> kind, Collectors.counting())));
        return byKind.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue())
                .collect(Collectors.joining(", "));
    }

    private static void comparison(StringBuilder md, Comparison c) {
        md.append("- A = ")
                .append(c.a().model())
                .append(" · 프롬프트 ")
                .append(c.a().promptVersion())
                .append(", B = ")
                .append(c.b().model())
                .append(" · 프롬프트 ")
                .append(c.b().promptVersion())
                .append('\n');
        md.append("- 둘 다 맞음 ")
                .append(c.both())
                .append(" · A만 맞음 ")
                .append(c.onlyA())
                .append(" · B만 맞음 ")
                .append(c.onlyB())
                .append(" · 둘 다 틀림 ")
                .append(c.neither())
                .append('\n');
        md.append("- 결과가 달라진 칸 ").append(c.changedResult()).append('\n');
        md.append("- 정답 쪽으로 고쳐 읽음: A ")
                .append(c.correctedA())
                .append(" · B ")
                .append(c.correctedB())
                .append('\n');
        if (!c.excludedPhotos().isEmpty()) {
            md.append("- 양쪽에서 뺀 사진: ")
                    .append(String.join(", ", new java.util.TreeSet<>(c.excludedPhotos())))
                    .append('\n');
        }
        if (!c.correctedOnlyB().isEmpty()) {
            md.append("\nB에서만 고쳐 읽은 칸\n\n| 사진 | 영역 | 번호 | 쓴 글자 | B가 읽은 글자 |\n|---|---|---|---|---|\n");
            for (CorrectedCell cell : c.correctedOnlyB()) {
                md.append("| ")
                        .append(cell.photo())
                        .append(" | ")
                        .append(cell.section())
                        .append(" | ")
                        .append(cell.no())
                        .append(" | ")
                        .append(cell(cell.written()))
                        .append(" | ")
                        .append(cell(cell.readB()))
                        .append(" |\n");
            }
        }
        md.append('\n');
    }

    private static void row(StringBuilder md, String key, String value) {
        md.append("| ").append(key).append(" | ").append(value).append(" |\n");
    }

    private static String models(Map<String, Integer> counts) {
        if (counts.isEmpty()) {
            return "-";
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + " " + e.getValue() + "장")
                .reduce((a, b) -> a + ", " + b)
                .orElseThrow();
    }

    private static String target(Metric m) {
        if (m.target() == null) {
            return "-";
        }
        return (m.direction() == Metric.Direction.ERROR_MAX ? "≤ " : "≥ ") + pct(m.target());
    }

    private static String status(Metric.Status s) {
        return switch (s) {
            case PASS -> "통과";
            case FAIL -> "미달";
            case INFO -> "표시만";
            case NOT_MEASURABLE -> "잴 수 없음";
        };
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.2f%%", v * 100);
    }

    private static String plain(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    /** 표 칸이 깨지지 않게 | 와 줄바꿈 치환. null은 빈 칸 */
    private static String cell(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("|", "\\|").replace("\n", " ");
    }
}
