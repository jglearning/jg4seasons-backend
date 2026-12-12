package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunStoreTest {

    @TempDir
    Path dir;

    private final List<CellOutcome> cells = List.of(new CellOutcome(
            "b1.jpg",
            "B",
            1,
            Label.WRONG,
            "cave",
            "cake",
            List.of("cakes"),
            null,
            "cake",
            false,
            AnswerResult.CORRECT,
            List.of("page=9")));

    @Test
    void 저장한_실행을_비교용으로_다시_읽는다() throws IOException {
        Path runDir = RunStore.write(dir, result(), "# 결과\n");
        RunCells loaded = RunStore.loadCells(runDir);

        assertThat(Files.readString(runDir.resolve("report.md"))).isEqualTo("# 결과\n");
        assertThat(Files.exists(runDir.resolve("run.json"))).isTrue();
        assertThat(loaded.setName()).isEqualTo("precheck");
        assertThat(loaded.setVersion()).isEqualTo(2);
        assertThat(loaded.model()).isEqualTo("model-a");
        assertThat(loaded.promptVersion()).isEqualTo("v1");
        assertThat(loaded.cells()).isEqualTo(cells);
        assertThat(loaded.failedPhotos()).containsExactly("x1.jpg");
        assertThat(runDir.getFileName().toString()).isEqualTo("20261212T100000Z-precheck-v2-requested");
    }

    @Test
    void 같은_이름_폴더가_있으면_번호를_붙여_따로_저장한다() {
        Path first = RunStore.write(dir, result(), "# 1\n");
        Path second = RunStore.write(dir, result(), "# 2\n");

        assertThat(second.getFileName().toString()).isEqualTo("20261212T100000Z-precheck-v2-requested-2");
        assertThat(first.resolve("report.md"))
                .usingCharset(StandardCharsets.UTF_8)
                .hasContent("# 1");
        assertThat(second.resolve("report.md"))
                .usingCharset(StandardCharsets.UTF_8)
                .hasContent("# 2");
    }

    @Test
    void 결과를_먼저_쓰고_결과_표는_나중에_쓸_수_있다() {
        Path runDir = RunStore.writeRun(dir, result());

        assertThat(runDir.resolve("run.json")).exists();
        assertThat(runDir.resolve("cells.jsonl")).exists();
        assertThat(runDir.resolve("report.md")).doesNotExist();

        RunStore.writeReport(runDir, "# 결과\n");
        assertThat(runDir.resolve("report.md"))
                .usingCharset(StandardCharsets.UTF_8)
                .hasContent("# 결과");
    }

    @Test
    void 반복_실행이면_실행마다_칸_파일을_쓴다() throws IOException {
        Path runDir = RunStore.writeRun(dir, repeated(3));

        assertThat(runDir.resolve("cells.jsonl")).exists();
        assertThat(runDir.resolve("cells-2.jsonl")).exists();
        assertThat(runDir.resolve("cells-3.jsonl")).exists();
        assertThat(runDir.resolve("cells-4.jsonl")).doesNotExist();
        assertThat(Files.readString(runDir.resolve("cells-2.jsonl"), StandardCharsets.UTF_8))
                .contains("\"read\":\"cave\"")
                .doesNotContain("\"read\":\"cove\"");
        assertThat(Files.readString(runDir.resolve("cells-3.jsonl"), StandardCharsets.UTF_8))
                .contains("\"read\":\"cove\"")
                .doesNotContain("\"read\":\"cave\"");
        assertThat(Files.readString(runDir.resolve("run.json"), StandardCharsets.UTF_8))
                .contains("\"stability\"")
                .contains("\"extraPasses\"")
                .doesNotContain("\"repeat\"");
        assertThat(RunStore.loadCells(runDir).cells()).isEqualTo(cells);
    }

    @Test
    void 칸_파일_이름은_1회차만_번호가_없다() {
        assertThat(RunStore.cellsFile(1)).isEqualTo("cells.jsonl");
        assertThat(RunStore.cellsFile(2)).isEqualTo("cells-2.jsonl");
        assertThat(RunStore.cellsFile(5)).isEqualTo("cells-5.jsonl");
    }

    @Test
    void 옛_형식_실행도_비교용으로_읽는다() throws IOException {
        Path runDir = Files.createDirectory(dir.resolve("old"));
        Files.writeString(runDir.resolve("run.json"), """
                {"record":{"requestedModel":"requested","modelsByPhotoCount":{"model-a":1},"resize":"1600",
                  "promptVersion":"v1","temperature":"unset","effort":"low","setName":"precheck","setVersion":2,
                  "sections":["B"],"purpose":"smoke","passes":2,"inputTokens":10,"outputTokens":1,
                  "priceInPerMTok":3.0,"priceOutPerMTok":15.0,"costUsd":0.0,"photosRequested":2,"tokenlessPhotos":0,
                  "failedPhotos":{"x1.jpg":"REFUSED"},
                  "secondPass":{"modelsByPhotoCount":{"model-a":1},"promptVersion":"v1","failedPhotos":{}},
                  "startedAt":"2026-12-12T10:00:00Z"},
                 "report":{},"repeat":{"changedResult":0},"photos":[]}
                """, StandardCharsets.UTF_8);
        Files.writeString(
                runDir.resolve("cells.jsonl"),
                new String(
                        Files.readAllBytes(RunStore.writeRun(dir, result()).resolve("cells.jsonl")),
                        StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);

        RunCells loaded = RunStore.loadCells(runDir);

        assertThat(loaded.setName()).isEqualTo("precheck");
        assertThat(loaded.setVersion()).isEqualTo(2);
        assertThat(loaded.model()).isEqualTo("model-a");
        assertThat(loaded.promptVersion()).isEqualTo("v1");
        assertThat(loaded.failedPhotos()).containsExactly("x1.jpg");
        assertThat(loaded.cells()).isEqualTo(cells);
    }

    @Test
    void 비교에_쓰는_칸이_빠진_실행은_거부() throws IOException {
        Path runDir = RunStore.writeRun(dir, result());
        Path runJson = runDir.resolve("run.json");
        Files.writeString(
                runJson,
                Files.readString(runJson, StandardCharsets.UTF_8).replace("\"setVersion\"", "\"setversion\""),
                StandardCharsets.UTF_8);

        assertThatThrownBy(() -> RunStore.loadCells(runDir))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비교용 칸이 빠짐: setVersion")
                .hasMessageContaining(runDir.toString());
    }

    @Test
    void 추가_실행_기록_수가_반복_횟수와_다르면_거부() {
        assertThatThrownBy(() -> record(3, List.of(pass(2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("passes");
        assertThatThrownBy(() -> record(1, List.of(pass(2)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 흔들림이_없으면_추가_실행도_없어야_한다() {
        RunRecord record = record(2, List.of(pass(2)));
        PassResult extra = new PassResult(2, cells, Metrics.compute(cells), List.of());

        assertThatThrownBy(() -> new RunResult(record, cells, Metrics.compute(cells), List.of(), List.of(extra), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private RunResult result() {
        RunRecord record = new RunRecord(
                "requested",
                Map.of("model-a", 1),
                "1600",
                "v1",
                "unset",
                "low",
                "precheck",
                2,
                List.of("B"),
                "smoke",
                1,
                10,
                1,
                3.0,
                15.0,
                0.0,
                2,
                0,
                Map.of("x1.jpg", "REFUSED"),
                List.of(),
                "2026-12-12T10:00:00Z");
        return new RunResult(record, cells, Metrics.compute(cells), List.of(), List.of(), null);
    }

    /** 1회차는 cells, n회차는 읽은 글자만 cove로 바꾼 칸 */
    private RunResult repeated(int passes) {
        List<RunRecord.PassRecord> records = new ArrayList<>();
        List<PassResult> extras = new ArrayList<>();
        for (int n = 2; n <= passes; n++) {
            records.add(pass(n));
            String read = n == 2 ? "cave" : "cove";
            List<CellOutcome> changed = cells.stream()
                    .map(c -> new CellOutcome(
                            c.photo(),
                            c.section(),
                            c.no(),
                            c.label(),
                            c.written(),
                            c.answer(),
                            c.accepted(),
                            c.hint(),
                            read,
                            false,
                            AnswerResult.WRONG,
                            c.photoTags()))
                    .toList();
            extras.add(new PassResult(n, changed, Metrics.compute(changed), List.of()));
        }
        Stability stability = new Stability(passes, 1, Set.of(), List.of(), 0, 0, 0, 0);
        return new RunResult(record(passes, records), cells, Metrics.compute(cells), List.of(), extras, stability);
    }

    private static RunRecord.PassRecord pass(int n) {
        return new RunRecord.PassRecord(n, Map.of("model-a", 1), "v1", Map.of());
    }

    private static RunRecord record(int passes, List<RunRecord.PassRecord> extraPasses) {
        return new RunRecord(
                "requested",
                Map.of("model-a", 1),
                "1600",
                "v1",
                "unset",
                "low",
                "precheck",
                2,
                List.of("B"),
                "smoke",
                passes,
                10,
                1,
                3.0,
                15.0,
                0.0,
                2,
                0,
                Map.of("x1.jpg", "REFUSED"),
                extraPasses,
                "2026-12-12T10:00:00Z");
    }
}
