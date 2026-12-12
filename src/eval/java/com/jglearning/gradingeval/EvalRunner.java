package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.compare.RunComparison;
import com.jglearning.gradingeval.manifest.EvalManifest;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellClass;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import com.jglearning.jg4seasons.wordtest.grading.Graded;
import com.jglearning.jg4seasons.wordtest.grading.Grading;
import com.jglearning.jg4seasons.wordtest.grading.Reading;
import com.jglearning.jg4seasons.wordtest.reading.AnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.ReadFailure;
import com.jglearning.jg4seasons.wordtest.reading.ReadResult;
import com.jglearning.jg4seasons.wordtest.reading.ReadValidation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 평가셋 실행: 사진마다 운영과 같은 읽기(`AnswerSheetReader.read`) → 검증(`ReadValidation.check`) → 판정(`Grading.grade`). 순차·재시도 없음.
 *
 * <p>읽기 실패({@link ReadFailure})는 조용히 버리지 않고 사진별 실패 종류로 남기며, 그 사진 칸은 지표에서 빠짐. 그 밖의 예외는 실행을 멈춤.
 */
public final class EvalRunner {

    private final AnswerSheetReader reader;
    private final Clock clock;

    public EvalRunner(AnswerSheetReader reader, Clock clock) {
        this.reader = reader;
        this.clock = clock;
    }

    public RunResult run(EvalManifest manifest, Path setDir, RunOptions options) {
        String startedAt = clock.instant().toString();
        Pass first = pass(manifest, setDir, options);
        Comparison repeat = null;
        long in = first.inputTokens, out = first.outputTokens;
        int requested = first.requested, tokenless = first.tokenless;
        if (options.repeat() == 2) {
            Pass second = pass(manifest, setDir, options);
            in += second.inputTokens;
            out += second.outputTokens;
            requested += second.requested;
            tokenless += second.tokenless;
            repeat = RunComparison.compare(first.runCells(manifest, options), second.runCells(manifest, options));
        }
        double cost = (in * options.priceInPerMTok() + out * options.priceOutPerMTok()) / 1_000_000.0;
        RunRecord record = new RunRecord(
                options.requestedModel(),
                first.modelCounts,
                options.resize().value(),
                first.promptVersion(),
                "unset",
                "low",
                manifest.setName(),
                manifest.setVersion(),
                manifest.photos().stream()
                        .map(EvalManifest.Photo::section)
                        .distinct()
                        .sorted()
                        .toList(),
                options.purpose().value(),
                options.repeat(),
                in,
                out,
                options.priceInPerMTok(),
                options.priceOutPerMTok(),
                cost,
                requested,
                tokenless,
                first.failed,
                startedAt);
        return new RunResult(record, first.cells, Metrics.compute(first.cells), repeat, first.photos);
    }

    private Pass pass(EvalManifest manifest, Path setDir, RunOptions options) {
        Pass pass = new Pass();
        for (EvalManifest.Photo photo : manifest.photos()) {
            pass.requested++;
            PhotoResizer.Prepared prepared =
                    PhotoResizer.prepare(readFile(setDir.resolve(photo.file())), photo.file(), options.resize());
            int itemCount = photo.items().size();
            ReadResult result;
            try {
                result = reader.read(prepared.bytes(), prepared.mediaType(), itemCount);
            } catch (ReadFailure failure) {
                // read 안에서 실패하면 응답 토큰을 알 수 없음(비용 과소로 표시)
                pass.tokenless++;
                pass.fail(photo, failure, null);
                continue;
            }
            pass.inputTokens += result.inputTokens();
            pass.outputTokens += result.outputTokens();
            pass.modelCounts.merge(result.model(), 1, Integer::sum);
            pass.promptVersions.add(result.promptVersion());
            List<Reading> readings;
            try {
                readings = ReadValidation.check(result, itemCount);
            } catch (ReadFailure failure) {
                pass.fail(photo, failure, result.model());
                continue;
            }
            Graded graded = Grading.grade(photo.toWordTestItems(), readings);
            List<CellOutcome> photoCells = new ArrayList<>(itemCount);
            for (int i = 0; i < itemCount; i++) {
                EvalManifest.Item item = photo.items().get(i);
                Reading reading = readings.get(i);
                photoCells.add(new CellOutcome(
                        photo.file(),
                        photo.section(),
                        item.no(),
                        item.label(),
                        item.written(),
                        item.answer(),
                        item.accepted(),
                        item.hint(),
                        reading.text(),
                        reading.unreadable(),
                        graded.answers().get(i).result(),
                        photo.tags()));
            }
            pass.cells.addAll(photoCells);
            int mismatches = (int) photoCells.stream()
                    .filter(c -> c.label() != Label.ILLEGIBLE)
                    .map(CellClass::of)
                    .filter(cls -> cls.automatic() && !cls.matchesLabel())
                    .count();
            pass.photos.add(new PhotoRow(
                    photo.file(), photo.section(), photo.tags(), itemCount, mismatches, result.model(), null));
        }
        return pass;
    }

    private static byte[] readFile(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("사진을 읽지 못함: " + file, e);
        }
    }

    /** pass 한 번의 누적값 */
    private static final class Pass {
        final List<CellOutcome> cells = new ArrayList<>();
        final List<PhotoRow> photos = new ArrayList<>();
        final Map<String, String> failed = new LinkedHashMap<>();
        final Map<String, Integer> modelCounts = new TreeMap<>();
        final TreeSet<String> promptVersions = new TreeSet<>();
        long inputTokens;
        long outputTokens;
        int requested;
        int tokenless;

        void fail(EvalManifest.Photo photo, ReadFailure failure, String model) {
            failed.put(photo.file(), failure.kind().name());
            photos.add(new PhotoRow(
                    photo.file(),
                    photo.section(),
                    photo.tags(),
                    0,
                    0,
                    model,
                    failure.kind().name()));
        }

        String promptVersion() {
            return promptVersions.isEmpty() ? "unknown" : String.join(",", promptVersions);
        }

        RunCells runCells(EvalManifest manifest, RunOptions options) {
            String model = RunRecord.modelLabel(modelCounts, options.requestedModel());
            return new RunCells(
                    manifest.setName(), manifest.setVersion(), model, promptVersion(), cells, failed.keySet());
        }
    }
}
