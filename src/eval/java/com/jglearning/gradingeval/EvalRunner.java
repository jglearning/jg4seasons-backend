package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.PassStability;
import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.compare.Stability;
import com.jglearning.gradingeval.manifest.EvalManifest;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.metrics.CellClass;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metrics;
import com.jglearning.jg4seasons.wordtest.grading.Graded;
import com.jglearning.jg4seasons.wordtest.grading.Grading;
import com.jglearning.jg4seasons.wordtest.grading.Reading;
import com.jglearning.jg4seasons.wordtest.grading.Section;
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
 * 평가셋 실행(repeat번, 실행마다 모든 사진): 사진마다 운영과 같은 읽기(`AnswerSheetReader.read`) → 검증(`ReadValidation.check`) → 판정(`Grading.grade`). 순차·재시도 없음.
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
        return run(manifest, prepare(manifest, setDir, options.resize()), options);
    }

    /**
     * 모든 사진을 모델 호출 전에 읽고 줄임. 손상 파일이 N번째에 있으면 앞 사진 비용만 내고 멈추는 것을 막음
     *
     * @throws IllegalArgumentException 읽을 수 없는 사진(몇 번째 사진인지 포함)
     */
    public static List<PhotoResizer.Prepared> prepare(EvalManifest manifest, Path setDir, Resize resize) {
        List<PhotoResizer.Prepared> prepared = new ArrayList<>();
        List<EvalManifest.Photo> photos = manifest.photos();
        for (int i = 0; i < photos.size(); i++) {
            String file = photos.get(i).file();
            try {
                prepared.add(PhotoResizer.prepare(readFile(setDir.resolve(file)), file, resize));
            } catch (IllegalArgumentException | UncheckedIOException e) {
                throw new IllegalArgumentException((i + 1) + "번 사진(" + file + "): " + e.getMessage(), e);
            }
        }
        return prepared;
    }

    /** @param prepared {@link #prepare}의 결과(사진 순서 그대로) */
    public RunResult run(EvalManifest manifest, List<PhotoResizer.Prepared> prepared, RunOptions options) {
        if (prepared.size() != manifest.photos().size()) {
            throw new IllegalArgumentException("준비한 사진 수가 manifest와 다름");
        }
        String startedAt = clock.instant().toString();
        List<Pass> passes = new ArrayList<>(options.repeat());
        for (int n = 1; n <= options.repeat(); n++) {
            int callsBefore = passes.stream().mapToInt(p -> p.requested).sum();
            passes.add(pass(manifest, prepared, n, callsBefore));
        }
        Pass first = passes.getFirst();
        long in = 0, out = 0;
        int requested = 0, tokenless = 0;
        for (Pass p : passes) {
            in += p.inputTokens;
            out += p.outputTokens;
            requested += p.requested;
            tokenless += p.tokenless;
        }
        List<RunRecord.PassRecord> extraRecords = new ArrayList<>();
        List<PassResult> extraResults = new ArrayList<>();
        for (int n = 2; n <= passes.size(); n++) {
            Pass p = passes.get(n - 1);
            extraRecords.add(new RunRecord.PassRecord(n, p.modelCounts, p.promptVersion(), p.failed));
            extraResults.add(new PassResult(n, p.cells, Metrics.compute(p.cells), p.photos));
        }
        Stability stability = passes.size() < 2
                ? null
                : PassStability.of(
                        passes.stream().map(p -> p.runCells(manifest, options)).toList());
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
                extraRecords,
                startedAt);
        return new RunResult(record, first.cells, Metrics.compute(first.cells), first.photos, extraResults, stability);
    }

    /**
     * @param number 실행 번호(1부터)
     * @param callsBefore 앞 실행들에서 이미 부른 횟수(설정 오류로 멈출 때 버려지는 호출 수 표시용)
     */
    private Pass pass(EvalManifest manifest, List<PhotoResizer.Prepared> preparedPhotos, int number, int callsBefore) {
        Pass pass = new Pass();
        for (int p = 0; p < manifest.photos().size(); p++) {
            EvalManifest.Photo photo = manifest.photos().get(p);
            PhotoResizer.Prepared prepared = preparedPhotos.get(p);
            pass.requested++;
            int itemCount = photo.items().size();
            ReadResult result;
            try {
                result = reader.read(prepared.bytes(), prepared.mediaType(), itemCount);
            } catch (ReadFailure failure) {
                if (failure.kind() == ReadFailure.Kind.CONFIG) {
                    // 키·권한·모델 이름 오류는 사진마다 같아 남은 호출이 낭비. 첫 사진에서 멈춤
                    throw new ConfigStop(number, p + 1, photo.file(), callsBefore + pass.requested - 1, failure);
                }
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
            Graded graded = Grading.grade(Section.fromDb(photo.section()), photo.toWordTestItems(), readings);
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

    /** 설정 오류(401·403·404)로 실행을 멈춤. 결과는 저장하지 않음(실행 명령 종료 코드 3) */
    public static final class ConfigStop extends RuntimeException {
        ConfigStop(int pass, int photoIndex, String file, int callsBefore, ReadFailure cause) {
            super(
                    pass + "회차 " + photoIndex + "번째 사진(" + file + ")에서 설정 오류(키·권한·모델 이름): " + cause.getMessage()
                            + ". 이미 호출 " + callsBefore + "회(결과 저장 안 함)",
                    cause);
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
