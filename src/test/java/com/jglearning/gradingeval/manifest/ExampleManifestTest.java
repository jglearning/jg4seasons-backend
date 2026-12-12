package com.jglearning.gradingeval.manifest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 공개 문서의 예시 manifest가 실제 검사를 통과하는지(문서와 코드가 어긋나지 않게) */
class ExampleManifestTest {

    private static final Path EXAMPLE = Path.of("docs/grading-eval/manifest-example.json");

    @TempDir
    Path dir;

    @Test
    void 예시_manifest가_검사를_통과한다() throws IOException {
        Files.copy(EXAMPLE, dir.resolve(ManifestLoader.FILE_NAME));
        Files.write(dir.resolve("photo-b-01.jpg"), new byte[] {1});
        Files.write(dir.resolve("photo-c-01.jpg"), new byte[] {1});

        EvalManifest manifest = ManifestLoader.load(dir);

        assertThat(manifest.photos()).hasSize(2);
        assertThat(manifest.photos().getFirst().items())
                .extracting(EvalManifest.Item::label)
                .contains(Label.CORRECT, Label.WRONG, Label.BLANK, Label.ILLEGIBLE);
    }
}
