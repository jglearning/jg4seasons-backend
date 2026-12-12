package com.jglearning.gradingeval;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.compare.RunComparison;
import com.jglearning.gradingeval.manifest.EvalManifest;
import com.jglearning.gradingeval.manifest.ManifestException;
import com.jglearning.gradingeval.manifest.ManifestLoader;
import com.jglearning.jg4seasons.wordtest.reading.AnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.AnthropicAnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.ReadRequests;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 실행: {@code ./gradlew gradingEval --args='--set <dir> --out <dir> --purpose smoke|baseline --price-in <n>
 * --price-out <n> [--resize 1600|none] [--model <id>] [--repeat 1~5] [--compare <runDir>]'}. 경로에 공백이 있으면 큰따옴표로 감쌈.
 * manifest만 검사(키·모델 호출 없음): {@code --args='--check <dir>'}.
 *
 * <p>키는 환경 변수 {@code JG4SEASONS_LLM_API_KEY}(운영과 같은 이름). 인자·키·manifest·비교 대상·사진·결과 폴더 검사가 모두 통과한 뒤에만 모델을 부름.
 * 호출 뒤에는 칸 결과를 먼저 저장하고 비교·결과 표를 씀. 요청은 운영과 같음(제한 시간 30초, SDK 재시도 0, effort low, 프롬프트 운영 파일).
 */
public final class GradingEvalMain {

    static final String KEY_ENV = "JG4SEASONS_LLM_API_KEY";
    static final String DEFAULT_MODEL = "claude-sonnet-5-5";
    static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private static final Set<String> FLAGS = Set.of(
            "--set",
            "--out",
            "--purpose",
            "--price-in",
            "--price-out",
            "--resize",
            "--model",
            "--repeat",
            "--compare",
            "--check");

    private GradingEvalMain() {}

    /** 모델 호출 부분. 테스트는 가짜 reader로 바꿈 */
    @FunctionalInterface
    interface ReaderFactory {
        AnswerSheetReader create(String apiKey, String model);
    }

    public static void main(String[] args) {
        System.exit(run(args, System.getenv(), Clock.systemUTC(), System.err));
    }

    static int run(String[] args, Map<String, String> env, Clock clock, PrintStream err) {
        return run(args, env, clock, err, GradingEvalMain::anthropicReader);
    }

    /** 종료 코드: 0 성공, 1 결과는 저장했지만 비교 실패·어느 회차라도 성공한 사진 0장·흔들림 비교 칸 0개, 2 모델 호출 전 검사 실패(비용 없음), 3 설정 오류로 멈춤 */
    static int run(String[] args, Map<String, String> env, Clock clock, PrintStream err, ReaderFactory readers) {
        Map<String, String> opts;
        RunOptions options;
        try {
            opts = parse(args);
            if (opts.containsKey("--check")) {
                if (opts.size() > 1) {
                    throw new IllegalArgumentException("--check는 다른 인자와 함께 쓰지 않음");
                }
                return check(Path.of(opts.get("--check")), err);
            }
            require(opts, "--set");
            require(opts, "--out");
            require(opts, "--purpose");
            require(opts, "--price-in");
            require(opts, "--price-out");
            options = new RunOptions(
                    Purpose.parse(opts.get("--purpose")),
                    Double.parseDouble(opts.get("--price-in")),
                    Double.parseDouble(opts.get("--price-out")),
                    parseRepeat(opts.getOrDefault("--repeat", "1")),
                    Resize.parse(opts.getOrDefault("--resize", "1600")),
                    opts.getOrDefault("--model", DEFAULT_MODEL));
        } catch (IllegalArgumentException e) {
            err.println("인자 오류: " + e.getMessage());
            return 2;
        }
        String key = env.get(KEY_ENV);
        if (key == null || key.isBlank()) {
            err.println("환경 변수 " + KEY_ENV + " 없음. 모델을 부르지 않고 종료");
            return 2;
        }
        Path setDir = Path.of(opts.get("--set"));
        EvalManifest manifest;
        try {
            manifest = ManifestLoader.load(setDir);
        } catch (ManifestException e) {
            err.println("manifest 오류: " + e.getMessage());
            return 2;
        }
        // 아래 검사는 모두 모델 호출 전. 호출 뒤에 실패하면 이미 낸 비용의 결과를 잃음
        RunCells previous = null;
        if (opts.containsKey("--compare")) {
            try {
                previous = RunStore.loadCells(Path.of(opts.get("--compare")));
            } catch (UncheckedIOException | IllegalArgumentException e) {
                err.println("비교 대상 오류: " + e.getMessage());
                return 2;
            }
            if (!previous.setName().equals(manifest.setName()) || previous.setVersion() != manifest.setVersion()) {
                err.println("비교 대상 오류: 평가셋이 다름(이전 " + previous.setName() + " v" + previous.setVersion() + ", 지금 "
                        + manifest.setName() + " v" + manifest.setVersion() + ")");
                return 2;
            }
        }
        List<PhotoResizer.Prepared> prepared;
        try {
            prepared = EvalRunner.prepare(manifest, setDir, options.resize());
        } catch (IllegalArgumentException e) {
            err.println("사진 오류: " + e.getMessage());
            return 2;
        }
        Path outRoot = Path.of(opts.get("--out"));
        try {
            RunStore.prepareRoot(outRoot);
        } catch (UncheckedIOException e) {
            err.println("결과 폴더 오류: " + e.getMessage());
            return 2;
        }

        int photos = manifest.photos().size();
        err.println("모델 호출 예정: 사진 " + photos + "장 × " + options.repeat() + "회 = " + photos * options.repeat() + "회");
        AnswerSheetReader reader = readers.create(key, options.requestedModel());
        RunResult result;
        try {
            result = new EvalRunner(reader, clock).run(manifest, prepared, options);
        } catch (EvalRunner.ConfigStop e) {
            err.println("설정 오류로 멈춤: " + e.getMessage());
            return 3;
        } finally {
            if (reader instanceof AutoCloseable closeable) {
                closeQuietly(closeable, err);
            }
        }
        Path runDir = RunStore.writeRun(outRoot, result);
        System.out.println("결과: " + runDir.toAbsolutePath());
        Comparison comparison = null;
        int code = 0;
        if (readFailures(result, err)) {
            code = 1;
        }
        if (previous != null) {
            try {
                comparison = RunComparison.compare(previous, result.runCells());
            } catch (IllegalArgumentException e) {
                err.println("비교 실패(칸 결과는 저장함): " + e.getMessage());
                code = 1;
            }
        }
        RunStore.writeReport(runDir, ReportWriter.render(result, comparison));
        return code;
    }

    private static AnswerSheetReader anthropicReader(String apiKey, String model) {
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .timeout(READ_TIMEOUT)
                .maxRetries(0)
                .build();
        return new AnthropicAnswerSheetReader(client, model, ReadRequests.loadPrompt());
    }

    private static void closeQuietly(AutoCloseable closeable, PrintStream err) {
        try {
            closeable.close();
        } catch (Exception e) {
            // 결과에는 영향 없음. 연결 정리 실패만 알림
            err.println("reader 정리 실패: " + e.getMessage());
        }
    }

    /** manifest만 검사(라벨 도구가 저장한 파일 확인용). 키·모델 호출 없음. 통과 0, 실패 2 */
    private static int check(Path setDir, PrintStream err) {
        EvalManifest manifest;
        try {
            manifest = ManifestLoader.load(setDir);
        } catch (ManifestException e) {
            err.println("manifest 오류: " + e.getMessage());
            return 2;
        }
        int cells = manifest.photos().stream().mapToInt(p -> p.items().size()).sum();
        err.println("manifest 검사 통과: " + manifest.setName() + " v" + manifest.setVersion() + ", 사진 "
                + manifest.photos().size() + "장, 칸 " + cells + "개");
        return 0;
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i < args.length; i += 2) {
            String flag = args[i];
            if (!FLAGS.contains(flag)) {
                throw new IllegalArgumentException("모르는 인자 " + flag);
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException(flag + " 값 없음");
            }
            if (opts.put(flag, args[i + 1]) != null) {
                throw new IllegalArgumentException(flag + " 두 번");
            }
        }
        return opts;
    }

    private static void require(Map<String, String> opts, String flag) {
        if (!opts.containsKey(flag)) {
            throw new IllegalArgumentException(flag + " 필요");
        }
    }

    /**
     * 회차별 읽기 실패를 알림. 결과 표에만 두면 뒤 회차가 모두 실패해 반복의 목적(흔들림)을 못 이뤄도 종료 코드 0으로 끝남
     *
     * @return 어느 회차라도 읽기에 성공한 사진이 없거나 흔들림을 비교할 칸이 없으면 true(종료 코드 1)
     */
    private static boolean readFailures(RunResult result, PrintStream err) {
        RunRecord r = result.record();
        int photos = result.photos().size();
        List<Map<String, String>> failedByPass = new ArrayList<>();
        failedByPass.add(r.failedPhotos());
        r.extraPasses().forEach(pass -> failedByPass.add(pass.failedPhotos()));
        boolean repeated = failedByPass.size() > 1;
        boolean failed = false;
        for (int n = 1; n <= failedByPass.size(); n++) {
            int count = failedByPass.get(n - 1).size();
            String prefix = repeated ? n + "회차 " : "";
            if (repeated) {
                err.println(prefix + "읽기 실패 " + count + "/" + photos + "장");
            }
            if (photos > 0 && count == photos) {
                err.println(prefix + "읽기에 성공한 사진 없음(결과는 저장함). 사진별 실패 종류는 결과 표에");
                failed = true;
            }
        }
        if (result.stability() != null && result.stability().comparedCells() == 0) {
            err.println("흔들림: 비교할 칸 없음(결과는 저장함). 결과 표 반복 실행 절 참고");
            failed = true;
        }
        return failed;
    }

    /** 숫자가 아니어도 범위 밖과 같은 문구(parseInt 기본 문구는 "For input string") */
    private static int parseRepeat(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(RunOptions.repeatMessage(value), e);
        }
    }
}
