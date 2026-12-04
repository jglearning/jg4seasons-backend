package com.jglearning.jg4seasons.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 집계용 뷰 usage_today·usage_daily_latest는 다른 모듈 표를 조인하는 유일한 예외라(ADR 0041) 수집 전용 계정만 읽는다. 앱 코드가 쓰면 모듈 경계가 뷰로 새어
 * 나가므로 소스 텍스트로 막는다. 표 usage_daily는 usage 모듈이 쓴다.
 */
class UsageViewGuardTest {

    private static final Path MAIN_SOURCES = Path.of("src/main/java");
    static final Pattern VIEW_NAME = Pattern.compile("\\b(usage_today|usage_daily_latest)\\b");

    @Test
    void 앱_코드는_집계용_뷰를_쓰지_않는다() throws IOException {
        List<String> found = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                scanned++;
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (VIEW_NAME.matcher(lines.get(i)).find()) {
                        found.add(file + ":" + (i + 1) + "  " + lines.get(i).strip());
                    }
                }
            }
        }
        // 필터를 잘못 고쳐 아무 파일도 읽지 않고 통과하는 것을 막는다
        assertThat(scanned).as("검사한 소스 파일 수").isPositive();
        assertThat(found).as("집계용 뷰는 수집 전용 계정만 읽는다(ADR 0041)").isEmpty();
    }

    @Test
    void 검사기가_뷰_이름을_찾고_usage_daily는_허용한다() {
        assertThat(VIEW_NAME.matcher("select * from usage_today").find()).isTrue();
        assertThat(VIEW_NAME.matcher("from usage_daily_latest where").find()).isTrue();
        assertThat(VIEW_NAME.matcher("insert into usage_daily (academy_id)").find())
                .isFalse();
        assertThat(VIEW_NAME.matcher("usage_today_extra").find()).isFalse();
    }
}
