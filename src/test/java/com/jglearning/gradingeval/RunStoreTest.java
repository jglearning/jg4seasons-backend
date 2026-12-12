package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunStoreTest {

    @TempDir
    Path dir;

    @Test
    void 저장한_실행을_비교용으로_다시_읽는다() throws IOException {
        List<CellOutcome> cells = List.of(new CellOutcome(
                "b1.jpg",
                "B",
                1,
                Label.WRONG,
                "lave",
                "lake",
                List.of("lakes"),
                null,
                "lake",
                false,
                AnswerResult.CORRECT,
                List.of("page=9")));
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
                "2026-12-12T10:00:00Z");
        RunResult result = new RunResult(record, cells, Metrics.compute(cells), null, List.of());

        Path runDir = RunStore.write(dir, result, "# 결과\n");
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
}
