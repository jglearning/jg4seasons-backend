package com.jglearning.gradingeval;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.jglearning.gradingeval.compare.Comparison;
import com.jglearning.gradingeval.compare.RunComparison;
import com.jglearning.gradingeval.manifest.EvalManifest;
import com.jglearning.gradingeval.manifest.ManifestException;
import com.jglearning.gradingeval.manifest.ManifestLoader;
import com.jglearning.jg4seasons.wordtest.reading.AnthropicAnswerSheetReader;
import com.jglearning.jg4seasons.wordtest.reading.ReadRequests;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 실행: {@code ./gradlew gradingEval -PevalArgs="--set <dir> --out <dir> --purpose smoke|baseline --price-in <n>
 * --price-out <n> [--resize 1600|none] [--model <id>] [--repeat 1|2] [--compare <runDir>]"}.
 *
 * <p>키는 환경 변수 {@code JG4SEASONS_LLM_API_KEY}(운영과 같은 이름). 인자·키·manifest 검사가 모두 통과한 뒤에만 모델을 부름. 요청은 운영과 같음(제한 시간 30초,
 * SDK 재시도 0, effort low, 프롬프트 운영 파일).
 */
public final class GradingEvalMain {

    static final String KEY_ENV = "JG4SEASONS_LLM_API_KEY";
    static final String DEFAULT_MODEL = "claude-sonnet-5-5";
    static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private static final Set<String> FLAGS = Set.of(
            "--set", "--out", "--purpose", "--price-in", "--price-out", "--resize", "--model", "--repeat", "--compare");

    private GradingEvalMain() {}

    public static void main(String[] args) {
        System.exit(run(args, System.getenv(), Clock.systemUTC(), System.err));
    }

    /** 종료 코드: 0 성공, 2 인자·키·manifest 오류(모델 호출 전) */
    static int run(String[] args, Map<String, String> env, Clock clock, PrintStream err) {
        Map<String, String> opts;
        RunOptions options;
        try {
            opts = parse(args);
            require(opts, "--set");
            require(opts, "--out");
            require(opts, "--purpose");
            require(opts, "--price-in");
            require(opts, "--price-out");
            options = new RunOptions(
                    Purpose.parse(opts.get("--purpose")),
                    Double.parseDouble(opts.get("--price-in")),
                    Double.parseDouble(opts.get("--price-out")),
                    Integer.parseInt(opts.getOrDefault("--repeat", "1")),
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
        Path previousDir = opts.containsKey("--compare") ? Path.of(opts.get("--compare")) : null;
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .apiKey(key)
                .timeout(READ_TIMEOUT)
                .maxRetries(0)
                .build();
        try (AnthropicAnswerSheetReader reader =
                new AnthropicAnswerSheetReader(client, options.requestedModel(), ReadRequests.loadPrompt())) {
            RunResult result = new EvalRunner(reader, clock).run(manifest, setDir, options);
            Comparison previous = previousDir == null
                    ? null
                    : RunComparison.compare(RunStore.loadCells(previousDir), result.runCells());
            Path out = RunStore.write(Path.of(opts.get("--out")), result, ReportWriter.render(result, previous));
            System.out.println("결과: " + out.toAbsolutePath());
            return 0;
        }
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
}
