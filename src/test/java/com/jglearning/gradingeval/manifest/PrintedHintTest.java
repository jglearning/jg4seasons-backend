package com.jglearning.gradingeval.manifest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 라벨 도구(scripts/grading/label-tool)와 같은 사례 표로 인쇄된 글자 판단을 묶음. 한쪽 식만 바뀌면 둘 중 하나가 실패 */
class PrintedHintTest {

    private static final Path CASES = Path.of("scripts/grading/label-tool/printed-hint-cases.json");

    @Test
    void 라벨_도구와_같은_사례표대로_판단한다() throws IOException {
        JsonNode cases =
                JsonMapper.builder().build().readTree(Files.readString(CASES)).get("cases");
        assertThat(cases.size()).isGreaterThan(10);
        for (JsonNode c : cases) {
            String section = c.get(0).asString();
            String hint = c.get(1).isNull() ? null : c.get(1).asString();
            boolean printed = c.get(2).asBoolean();
            Optional<String> letter =
                    c.get(3).isNull() ? Optional.empty() : Optional.of(c.get(3).asString());
            assertThat(PrintedHint.isPrinted(section, hint))
                    .as("%s %s", section, hint)
                    .isEqualTo(printed);
            assertThat(PrintedHint.letter(section, hint))
                    .as("%s %s", section, hint)
                    .isEqualTo(letter);
        }
    }
}
