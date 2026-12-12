package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GradingEvalMainTest {

    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @Test
    void API_키가_없으면_모델_호출_전에_종료() {
        int code = GradingEvalMain.run(
                new String[] {"--set", "s", "--out", "o", "--purpose", "smoke", "--price-in", "3", "--price-out", "15"},
                Map.of(),
                Clock.systemUTC(),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("JG4SEASONS_LLM_API_KEY");
    }

    @Test
    void 단가가_없으면_종료() {
        int code = GradingEvalMain.run(
                new String[] {"--set", "s", "--out", "o", "--purpose", "smoke"},
                Map.of("JG4SEASONS_LLM_API_KEY", "x"),
                Clock.systemUTC(),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("--price-in");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "NaN", "Infinity", "-1"})
    void 단가가_0이거나_수가_아니면_종료(String price) {
        int code = GradingEvalMain.run(
                new String[] {"--set", "s", "--out", "o", "--purpose", "smoke", "--price-in", price, "--price-out", "15"
                },
                Map.of("JG4SEASONS_LLM_API_KEY", "x"),
                Clock.systemUTC(),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("단가");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "6", "abc"})
    void 반복_횟수가_1에서_5가_아니면_종료(String repeat) {
        int code = GradingEvalMain.run(
                new String[] {
                    "--set",
                    "s",
                    "--out",
                    "o",
                    "--purpose",
                    "smoke",
                    "--price-in",
                    "3",
                    "--price-out",
                    "15",
                    "--repeat",
                    repeat
                },
                Map.of("JG4SEASONS_LLM_API_KEY", "x"),
                Clock.systemUTC(),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("--repeat는 1~5: " + repeat);
    }

    @Test
    void 모르는_인자는_종료() {
        int code = GradingEvalMain.run(
                new String[] {"--set", "s", "--bogus", "1"},
                Map.of("JG4SEASONS_LLM_API_KEY", "x"),
                Clock.systemUTC(),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("--bogus");
    }
}
