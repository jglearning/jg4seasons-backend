package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.gradingeval.manifest.EvalManifest;
import com.jglearning.gradingeval.manifest.Label;
import com.jglearning.gradingeval.manifest.Split;
import com.jglearning.gradingeval.metrics.CellOutcome;
import com.jglearning.gradingeval.metrics.Metric;
import com.jglearning.jg4seasons.wordtest.grading.AnswerResult;
import com.jglearning.jg4seasons.wordtest.reading.AnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.ReadFailure;
import com.jglearning.jg4seasons.wordtest.reading.ReadItem;
import com.jglearning.jg4seasons.wordtest.reading.ReadResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvalRunnerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private final FakeReader reader = new FakeReader();

    @Test
    void 사진마다_읽고_판정해_칸_결과를_만든다() throws IOException {
        EvalManifest manifest =
                manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT), item(2, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 100, 20, "cake", "zoon"));

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.cells())
                .extracting(CellOutcome::no, CellOutcome::read, CellOutcome::result)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, "cake", AnswerResult.CORRECT),
                        org.assertj.core.groups.Tuple.tuple(2, "zoon", AnswerResult.WRONG));
        assertThat(run.report().total().metric(Metric.CORRECT_AS_WRONG).numerator())
                .isEqualTo(1);
        assertThat(run.record().startedAt()).isEqualTo("2026-12-12T10:00:00Z");
        assertThat(run.record().promptVersion()).isEqualTo("v1");
        assertThat(run.record().temperature()).isEqualTo("unset");
    }

    @Test
    void 읽기_실패_사진은_지표에서_빠지고_건수로_남는다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 100, 20, "cake"));
        reader.on("b2.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.REFUSED, "거절");
        });

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.report().total().metric(Metric.AUTO_START).denominator()).isEqualTo(1);
        assertThat(run.record().failedPhotos()).containsEntry("b2.jpg", "REFUSED");
        assertThat(run.photos().get(1).failure()).isEqualTo("REFUSED");
    }

    @Test
    void 설정_오류는_다음_사진을_읽지_않고_멈춘다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.CONFIG, "모델 없음");
        });
        reader.on("b2.jpg", () -> {
            throw new AssertionError("설정 오류 뒤에 다음 사진을 읽음");
        });

        assertThatThrownBy(() -> runner().run(manifest, dir, options(1)))
                .isInstanceOf(EvalRunner.ConfigStop.class)
                .hasMessageContaining("b1.jpg");
    }

    @Test
    void A_D_사진도_읽지만_지표에는_넣지_않는다() throws IOException {
        EvalManifest manifest = manifest(
                photo("a1.jpg", "A", item(1, "사과", Label.CORRECT)),
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)));
        reader.on("a1.jpg", () -> result("m-1", 10, 1, "사과"));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.cells()).hasSize(2);
        assertThat(run.report().total().metric(Metric.AUTO_START).denominator()).isEqualTo(1);
        assertThat(run.report().excluded().getFirst().cells()).isEqualTo(1);
    }

    @Test
    void 토큰과_비용을_합산한다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 1_000, 200, "cake"));
        reader.on("b2.jpg", () -> result("m-1", 3_000, 800, "soon"));

        RunRecord record = runner().run(manifest, dir, options(1)).record();

        assertThat(record.inputTokens()).isEqualTo(4_000);
        assertThat(record.outputTokens()).isEqualTo(1_000);
        // 입력 3$/MTok, 출력 15$/MTok → 0.012 + 0.015
        assertThat(record.costUsd()).isEqualTo(0.027, org.assertj.core.data.Offset.offset(1e-12));
        assertThat(record.photosRequested()).isEqualTo(2);
    }

    @Test
    void 개수가_다른_응답의_토큰도_합산한다() throws IOException {
        EvalManifest manifest =
                manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT), item(2, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 500, 50, "cake"));

        RunRecord record = runner().run(manifest, dir, options(1)).record();

        assertThat(record.failedPhotos()).containsEntry("b1.jpg", "COUNT_MISMATCH");
        assertThat(record.inputTokens()).isEqualTo(500);
        assertThat(record.tokenlessPhotos()).isZero();
    }

    @Test
    void read에서_던진_실패는_토큰_미집계로_표시한다() throws IOException {
        EvalManifest manifest = manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)));
        reader.on("b1.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.TRUNCATED, "잘림");
        });

        RunRecord record = runner().run(manifest, dir, options(1)).record();

        assertThat(record.tokenlessPhotos()).isEqualTo(1);
        assertThat(record.photosRequested()).isEqualTo(1);
    }

    @Test
    void 사진마다_실제_응답_모델을_남긴다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("model-main", 1, 1, "cake"));
        reader.on("b2.jpg", () -> result("model-fallback", 1, 1, "soon"));

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.record().modelsByPhotoCount())
                .containsEntry("model-main", 1)
                .containsEntry("model-fallback", 1);
        assertThat(run.photos().get(1).model()).isEqualTo("model-fallback");
        assertThat(run.runCells().model()).contains("model-main").contains("model-fallback");
    }

    @Test
    void repeat_2면_두_번째_실행과의_흔들리는_칸_수를_기록한다() throws IOException {
        EvalManifest manifest =
                manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT), item(2, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake", "soon"));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake", "zoon"));

        RunResult run = runner().run(manifest, dir, options(2));

        assertThat(run.stability()).isNotNull();
        assertThat(run.stability().unstable()).hasSize(1);
        assertThat(run.record().passes()).isEqualTo(2);
        assertThat(run.record().inputTokens()).isEqualTo(20);
        assertThat(run.cells().get(1).read()).isEqualTo("soon");
    }

    @Test
    void repeat_3이면_실행마다_칸_결과와_지표를_보관한다() throws IOException {
        EvalManifest manifest = manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cove"));
        reader.on("b1.jpg", () -> result("m-2", 10, 1, "cave"));

        RunResult run = runner().run(manifest, dir, options(3));

        assertThat(run.extraPasses()).extracting(PassResult::pass).containsExactly(2, 3);
        assertThat(run.extraPasses().get(1).cells().getFirst().read()).isEqualTo("cave");
        assertThat(run.extraPasses().get(0).report()).isNotNull();
        assertThat(run.record().extraPasses())
                .extracting(RunRecord.PassRecord::pass)
                .containsExactly(2, 3);
        assertThat(run.record().extraPasses().get(1).modelsByPhotoCount()).containsExactly(Map.entry("m-2", 1));
        assertThat(run.stability().passes()).isEqualTo(3);
        assertThat(run.record().inputTokens()).isEqualTo(30);
        assertThat(run.record().photosRequested()).isEqualTo(3);
        assertThat(run.cells().getFirst().read()).isEqualTo("cake");
    }

    @Test
    void repeat_2면_두_번째_실행의_실패와_응답_모델도_남긴다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));
        reader.on("b1.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.TIMEOUT, "느림");
        });
        reader.on("b2.jpg", () -> result("m-1", 10, 1, "soon"));
        reader.on("b2.jpg", () -> result("m-2", 10, 1, "soon"));

        RunRecord record = runner().run(manifest, dir, options(2)).record();

        assertThat(record.failedPhotos()).isEmpty();
        assertThat(record.extraPasses()).singleElement().satisfies(second -> {
            assertThat(second.failedPhotos()).containsExactly(Map.entry("b1.jpg", "TIMEOUT"));
            assertThat(second.modelsByPhotoCount()).containsExactly(Map.entry("m-2", 1));
        });
    }

    @Test
    void 두_번째_실행에서만_실패한_사진은_1회차_지표에_남는다() throws IOException {
        EvalManifest manifest = manifest(
                photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)),
                photo("b2.jpg", "B", item(1, "soon", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));
        reader.on("b2.jpg", () -> result("m-1", 10, 1, "soon"));
        reader.on("b2.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.TIMEOUT, "느림");
        });

        RunResult run = runner().run(manifest, dir, options(2));

        assertThat(run.cells()).extracting(CellOutcome::photo).containsExactly("b1.jpg", "b2.jpg");
        assertThat(run.stability().excludedPhotos()).containsExactly("b2.jpg");
        assertThat(run.stability().comparedCells()).isEqualTo(1);
        // 1회차 지표는 흔들림 계산에서 뺀 사진의 칸도 그대로 집계
        assertThat(run.report().total().metric(Metric.ACCURACY_ERROR).denominator())
                .isEqualTo(2);
    }

    @Test
    void 반복_횟수_1과_5는_받는다() {
        assertThatCode(() -> options(1)).doesNotThrowAnyException();
        assertThatCode(() -> options(RunOptions.MAX_REPEAT)).doesNotThrowAnyException();
        assertThat(RunOptions.MAX_REPEAT).isEqualTo(5);
    }

    @Test
    void 세_번째_실행에서_설정_오류면_멈춘다() throws IOException {
        EvalManifest manifest = manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));
        reader.on("b1.jpg", () -> {
            throw new ReadFailure(ReadFailure.Kind.CONFIG, "키 만료");
        });

        assertThatThrownBy(() -> runner().run(manifest, dir, options(3)))
                .isInstanceOf(EvalRunner.ConfigStop.class)
                .hasMessageContaining("3회차 1번째 사진(b1.jpg)")
                .hasMessageContaining("이미 호출 2회");
    }

    @Test
    void repeat_1이면_추가_실행과_흔들림이_없다() throws IOException {
        EvalManifest manifest = manifest(photo("b1.jpg", "B", item(1, "cake", Label.CORRECT)));
        reader.on("b1.jpg", () -> result("m-1", 10, 1, "cake"));

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.extraPasses()).isEmpty();
        assertThat(run.record().extraPasses()).isEmpty();
        assertThat(run.stability()).isNull();
    }

    @Test
    void 사진별_라벨과_다름은_자동_판정한_칸만_illegible은_빼고_센다() throws IOException {
        EvalManifest manifest = manifest(photo(
                "b1.jpg",
                "B",
                item(1, "cake", Label.CORRECT),
                item(2, "soon", Label.CORRECT),
                item(3, "cup", Label.CORRECT),
                item(4, "gravel", Label.ILLEGIBLE)));
        reader.on(
                "b1.jpg",
                () -> new ReadResult(
                        List.of(
                                new ReadItem(1, "cake", false),
                                new ReadItem(2, "zoon", false),
                                new ReadItem(3, null, true),
                                new ReadItem(4, "grvael", false)),
                        "m-1",
                        "v1",
                        10,
                        1));

        RunResult run = runner().run(manifest, dir, options(1));

        assertThat(run.cells().get(2).result()).isEqualTo(AnswerResult.UNCLEAR);
        assertThat(run.photos().getFirst().mismatches()).isEqualTo(1);
    }

    // --- 도우미 ---

    private EvalRunner runner() {
        return new EvalRunner(reader, CLOCK);
    }

    private static RunOptions options(int repeat) {
        return new RunOptions(Purpose.SMOKE, 3.0, 15.0, repeat, Resize.NONE, "requested-model");
    }

    private EvalManifest manifest(EvalManifest.Photo... photos) throws IOException {
        for (EvalManifest.Photo p : photos) {
            Files.write(dir.resolve(p.file()), p.file().getBytes(StandardCharsets.UTF_8));
        }
        return new EvalManifest("precheck", 1, true, List.of(new EvalManifest.Revision(1, 0, "처음")), List.of(photos));
    }

    private static EvalManifest.Photo photo(String file, String section, EvalManifest.Item... items) {
        return new EvalManifest.Photo(file, "L1-B1-01", section, "s-1", Split.DEV, List.of("t"), List.of(items));
    }

    private static EvalManifest.Item item(int no, String answer, Label label) {
        return new EvalManifest.Item(no, answer, List.of(), null, label, null, List.of());
    }

    private static ReadResult result(String model, long in, long out, String... texts) {
        List<ReadItem> items = new java.util.ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            items.add(new ReadItem(i + 1, texts[i], false));
        }
        return new ReadResult(items, model, "v1", in, out);
    }

    /** 사진 내용(= 파일 이름 바이트)별로 정해진 응답을 차례로 돌려준다 */
    private static final class FakeReader implements AnswerSheetReader {

        private final Map<String, Deque<Supplier<ReadResult>>> answers = new HashMap<>();

        void on(String file, Supplier<ReadResult> answer) {
            answers.computeIfAbsent(file, k -> new ArrayDeque<>()).add(answer);
        }

        @Override
        public ReadResult read(byte[] image, String mediaType, int itemCount) {
            Deque<Supplier<ReadResult>> queue = answers.get(new String(image, StandardCharsets.UTF_8));
            Supplier<ReadResult> next = queue.size() > 1 ? queue.poll() : queue.peek();
            return next.get();
        }
    }
}
