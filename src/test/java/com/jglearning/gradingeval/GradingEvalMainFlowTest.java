package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.wordtest.reading.AnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.ReadFailure;
import com.jglearning.jg4seasons.wordtest.reading.ReadItem;
import com.jglearning.jg4seasons.wordtest.reading.ReadResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 실행 명령의 순서: 모델 호출 전 검사, 호출 뒤에는 저장을 먼저(가짜 reader) */
class GradingEvalMainFlowTest {

    private static final Map<String, String> ENV = Map.of("JG4SEASONS_LLM_API_KEY", "x");

    @TempDir
    Path dir;

    private Path set;
    private Path out;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private int readerCreated;
    private String readAs = "cake";
    private ReadFailure.Kind failWith;
    private int readCount;
    private java.util.function.IntPredicate failOnCall;
    private String errAtFirstRead;

    @BeforeEach
    void 평가셋() throws IOException {
        set = dir.resolve("set");
        out = dir.resolve("out");
        Files.createDirectories(set);
        writeManifest("correct", null);
        Files.write(set.resolve("b1.jpg"), new byte[] {1, 2, 3});
    }

    @Test
    void 정상_실행은_결과를_저장하고_0() throws IOException {
        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");

        assertThat(code).isZero();
        assertThat(readerCreated).isEqualTo(1);
        assertThat(onlyRunDir().resolve("report.md")).exists();
    }

    @Test
    void 모델_호출_전에_호출_예정_횟수를_알린다() throws IOException {
        Files.write(set.resolve("b2.jpg"), new byte[] {4, 5, 6});
        writeManifestTwoPhotos();

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none", "--repeat", "3");

        assertThat(code).isZero();
        assertThat(readCount).isEqualTo(6);
        assertThat(errAtFirstRead).contains("모델 호출 예정: 사진 2장 × 3회 = 6회");
        assertThat(onlyRunDir().resolve("cells-3.jsonl")).exists();
    }

    @Test
    void 비교_대상_폴더가_없으면_모델_호출_전에_2() {
        int code = run(
                clockAt("2026-12-12T10:00:00Z"),
                "--resize",
                "none",
                "--compare",
                dir.resolve("nope").toString());

        assertThat(code).isEqualTo(2);
        assertThat(readerCreated).isZero();
        assertThat(err()).contains("이전 실행");
    }

    @Test
    void 비교_대상의_평가셋_버전이_다르면_모델_호출_전에_2() throws IOException {
        run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");
        Path previous = onlyRunDir();
        writeManifestVersion(2);

        int code = run(clockAt("2026-12-12T11:00:00Z"), "--resize", "none", "--compare", previous.toString());

        assertThat(code).isEqualTo(2);
        assertThat(readerCreated).isEqualTo(1);
        assertThat(err()).contains("평가셋이 다름");
    }

    @Test
    void 이미지로_읽을_수_없는_사진은_모델_호출_전에_2() {
        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "1600");

        assertThat(code).isEqualTo(2);
        assertThat(readerCreated).isZero();
        assertThat(err()).contains("b1.jpg");
    }

    @Test
    void 결과_폴더가_파일이면_모델_호출_전에_2() throws IOException {
        Files.writeString(out, "file");

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");

        assertThat(code).isEqualTo(2);
        assertThat(readerCreated).isZero();
    }

    @Test
    void 호출_뒤_비교가_실패해도_결과는_저장하고_1() throws IOException {
        run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");
        Path previous = onlyRunDir();
        // 버전을 올리지 않고 라벨을 고침 → 비교는 호출 뒤에야 알 수 있음
        writeManifest("wrong", "cak");

        int code = run(clockAt("2026-12-12T11:00:00Z"), "--resize", "none", "--compare", previous.toString());

        assertThat(code).isEqualTo(1);
        assertThat(err()).contains("라벨이 다름");
        List<Path> runs = runDirs();
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).resolve("run.json")).exists();
        assertThat(runs.get(1).resolve("report.md")).exists();
    }

    @Test
    void 설정_오류면_첫_사진에서_멈추고_3() throws IOException {
        failWith = ReadFailure.Kind.CONFIG;

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");

        assertThat(code).isEqualTo(3);
        assertThat(err()).contains("설정 오류").contains("b1.jpg");
        assertThat(runDirs()).isEmpty();
    }

    @Test
    void 성공한_사진이_없으면_결과는_저장하고_1() throws IOException {
        failWith = ReadFailure.Kind.REFUSED;

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none");

        assertThat(code).isEqualTo(1);
        assertThat(err()).contains("읽기에 성공한 사진 없음");
        assertThat(onlyRunDir().resolve("run.json")).exists();
    }

    @Test
    void 반복_실행이면_회차별_읽기_실패_장수를_알린다() throws IOException {
        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none", "--repeat", "2");

        assertThat(code).isZero();
        assertThat(err()).contains("1회차 읽기 실패 0/1장").contains("2회차 읽기 실패 0/1장");
    }

    @Test
    void 뒤_회차에서_모든_사진이_실패하면_알리고_1() throws IOException {
        failOnCall = call -> call >= 2;

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none", "--repeat", "3");

        assertThat(code).isEqualTo(1);
        assertThat(err())
                .contains("2회차 읽기 실패 1/1장")
                .contains("2회차 읽기에 성공한 사진 없음")
                .contains("흔들림: 비교할 칸 없음")
                .doesNotContain("1회차 읽기에 성공한 사진 없음");
        assertThat(onlyRunDir().resolve("cells-3.jsonl")).exists();
    }

    @Test
    void 일회차만_모두_실패하면_일회차라고_알린다() throws IOException {
        failOnCall = call -> call == 1;

        int code = run(clockAt("2026-12-12T10:00:00Z"), "--resize", "none", "--repeat", "2");

        assertThat(code).isEqualTo(1);
        assertThat(err()).contains("1회차 읽기에 성공한 사진 없음").doesNotContain("2회차 읽기에 성공한 사진 없음");
    }

    @Test
    void check는_키_없이_manifest만_검사하고_0() throws IOException {
        Files.write(set.resolve("b2.jpg"), new byte[] {4, 5, 6});
        writeManifestTwoPhotos();

        int code = check("--check", set.toString());

        assertThat(code).isZero();
        assertThat(readerCreated).isZero();
        assertThat(err()).contains("manifest 검사 통과: precheck v1, 사진 2장, 칸 2개");
    }

    @Test
    void check는_확정_전_manifest를_거부하고_2() throws IOException {
        Files.writeString(
                set.resolve("manifest.json"),
                Files.readString(set.resolve("manifest.json")).replace("\"confirmed\":true", "\"confirmed\":false"));

        int code = check("--check", set.toString());

        assertThat(code).isEqualTo(2);
        assertThat(readerCreated).isZero();
        assertThat(err()).contains("manifest 오류: 라벨 확정 전");
    }

    @Test
    void check는_다른_인자와_함께_쓰면_2() {
        int code = check("--check", set.toString(), "--out", out.toString());

        assertThat(code).isEqualTo(2);
        assertThat(err()).contains("인자 오류: --check는 다른 인자와 함께 쓰지 않음");
    }

    // --- 도우미 ---

    /** 키 없는 환경으로 실행. reader를 만들면 readerCreated가 늘어남 */
    private int check(String... args) {
        return GradingEvalMain.run(
                args,
                Map.of(),
                clockAt("2026-12-12T10:00:00Z"),
                new PrintStream(err, true, StandardCharsets.UTF_8),
                (key, model) -> {
                    readerCreated++;
                    return fakeReader();
                });
    }

    private int run(Clock clock, String... extra) {
        List<String> args = new ArrayList<>(List.of(
                "--set", set.toString(),
                "--out", out.toString(),
                "--purpose", "smoke",
                "--price-in", "3",
                "--price-out", "15"));
        args.addAll(List.of(extra));
        return GradingEvalMain.run(
                args.toArray(String[]::new),
                ENV,
                clock,
                new PrintStream(err, true, StandardCharsets.UTF_8),
                (key, model) -> {
                    readerCreated++;
                    return fakeReader();
                });
    }

    private AnswerSheetReader fakeReader() {
        return (image, mediaType, itemCount) -> {
            if (readCount++ == 0) {
                errAtFirstRead = err();
            }
            if (failWith != null) {
                throw new ReadFailure(failWith, "가짜 실패");
            }
            if (failOnCall != null && failOnCall.test(readCount)) {
                throw new ReadFailure(ReadFailure.Kind.TIMEOUT, "가짜 실패");
            }
            return new ReadResult(List.of(new ReadItem(1, readAs, false)), "m-1", "v1", 10, 2);
        };
    }

    private static Clock clockAt(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private Path onlyRunDir() throws IOException {
        List<Path> runs = runDirs();
        assertThat(runs).hasSize(1);
        return runs.getFirst();
    }

    private List<Path> runDirs() throws IOException {
        try (Stream<Path> s = Files.list(out)) {
            return s.sorted().toList();
        }
    }

    private void writeManifest(String label, String written) throws IOException {
        writeManifest(1, label, written);
    }

    private void writeManifestTwoPhotos() throws IOException {
        Files.writeString(set.resolve("manifest.json"), """
                {"setName":"precheck","setVersion":1,"confirmed":true,
                 "revisions":[{"version":1,"changedItems":0,"reason":"r"}],
                 "photos":[
                  {"file":"b1.jpg","lessonCode":"L1-B1-01","section":"B","studentId":"s-1","split":"DEV","tags":[],
                   "items":[{"no":1,"answer":"cake","accepted":[],"hint":null,"label":"correct","written":null,"tags":[]}]},
                  {"file":"b2.jpg","lessonCode":"L1-B1-01","section":"B","studentId":"s-1","split":"DEV","tags":[],
                   "items":[{"no":1,"answer":"cake","accepted":[],"hint":null,"label":"correct","written":null,"tags":[]}]}]}
                """);
    }

    private void writeManifestVersion(int version) throws IOException {
        writeManifest(version, "correct", null);
    }

    private void writeManifest(int version, String label, String written) throws IOException {
        StringBuilder revisions = new StringBuilder();
        for (int v = 1; v <= version; v++) {
            revisions
                    .append(v == 1 ? "" : ",")
                    .append("{\"version\":%d,\"changedItems\":0,\"reason\":\"r\"}".formatted(v));
        }
        String writtenJson = written == null ? "null" : "\"" + written + "\"";
        String json = """
                {"setName":"precheck","setVersion":%d,"confirmed":true,"revisions":[%s],
                 "photos":[{"file":"b1.jpg","lessonCode":"L1-B1-01","section":"B","studentId":"s-1","split":"DEV","tags":[],
                   "items":[{"no":1,"answer":"cake","accepted":[],"hint":null,"label":"%s","written":%s,"tags":[]}]}]}
                """.formatted(version, revisions, label, writtenJson);
        Files.writeString(set.resolve("manifest.json"), json);
    }
}
