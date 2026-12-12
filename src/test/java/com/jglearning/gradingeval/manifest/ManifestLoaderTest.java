package com.jglearning.gradingeval.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ManifestLoaderTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path dir;

    private Map<String, Object> manifest;

    @BeforeEach
    void 정상_평가셋() {
        manifest = new LinkedHashMap<>();
        manifest.put("setName", "precheck");
        manifest.put("setVersion", 1);
        manifest.put("confirmed", true);
        manifest.put("revisions", new ArrayList<>(List.of(revision(1, 0, "처음"))));
        manifest.put(
                "photos",
                new ArrayList<>(List.of(
                        photo(
                                "b1.jpg",
                                "B",
                                "s-1",
                                "DEV",
                                item(1, "different", null, "correct", null),
                                item(2, "top", null, "wrong", "tap"),
                                item(3, "ground", "g", "correct", "round")),
                        photo("c1.jpg", "C", "s-2", "TEST", item(1, "lake", null, "blank", null)))));
    }

    @Test
    void 정상_manifest를_읽는다() throws IOException {
        EvalManifest loaded = load();

        assertThat(loaded.setName()).isEqualTo("precheck");
        assertThat(loaded.setVersion()).isEqualTo(1);
        assertThat(loaded.confirmed()).isTrue();
        assertThat(loaded.revisions()).containsExactly(new EvalManifest.Revision(1, 0, "처음"));
        assertThat(loaded.photos()).hasSize(2);
        EvalManifest.Photo b = loaded.photos().getFirst();
        assertThat(b.file()).isEqualTo("b1.jpg");
        assertThat(b.lessonCode()).isEqualTo("L1-B1-01");
        assertThat(b.section()).isEqualTo("B");
        assertThat(b.studentId()).isEqualTo("s-1");
        assertThat(b.split()).isEqualTo(Split.DEV);
        assertThat(b.tags()).isEmpty();
        assertThat(b.items())
                .containsExactly(
                        new EvalManifest.Item(1, "different", List.of(), null, Label.CORRECT, null, List.of()),
                        new EvalManifest.Item(2, "top", List.of(), null, Label.WRONG, "tap", List.of()),
                        new EvalManifest.Item(3, "ground", List.of(), "g", Label.CORRECT, "round", List.of()));
        assertThat(loaded.photos().get(1).items().getFirst().label()).isEqualTo(Label.BLANK);
    }

    @Test
    void 사진_문항을_판정용_문항으로_바꾼다() throws IOException {
        var items = load().photos().getFirst().toWordTestItems();

        assertThat(items).hasSize(3);
        assertThat(items.get(2).id()).isEqualTo(3);
        assertThat(items.get(2).no()).isEqualTo(3);
        assertThat(items.get(2).answer()).isEqualTo("ground");
        assertThat(items.get(2).hint()).isEqualTo("g");
        assertThat(items.get(2).prompt()).isEmpty();
    }

    @Test
    void 확정되지_않은_평가셋은_거부() throws IOException {
        manifest.put("confirmed", false);

        assertRejected("라벨 확정 전");
    }

    @Test
    void wrong_라벨에_쓴_글자가_없으면_거부() throws IOException {
        itemOf(0, 1).put("written", null);

        assertRejected("1번 사진(b1.jpg) 2번: wrong에는 written 필수");
    }

    @Test
    void blank_illegible에_written이_있으면_거부() throws IOException {
        itemOf(1, 0).put("written", "lake");

        assertRejected("2번 사진(c1.jpg) 1번: blank에는 written을 쓰지 않음");
    }

    @Test
    void 인쇄된_글자_문항의_correct에_written이_없으면_거부() throws IOException {
        itemOf(0, 2).put("written", null);

        assertRejected("1번 사진(b1.jpg) 3번: 인쇄된 글자가 있는 문항은 correct에도 written 필수");
    }

    @Test
    void D_영역의_첫_글자_hint도_인쇄된_글자_문항() throws IOException {
        replacePhotos(photo("d1.jpg", "D", "s-1", "DEV", item(1, "importance", "i (중요성 · 명)", "correct", null)));

        assertRejected("1번 사진(d1.jpg) 1번: 인쇄된 글자가 있는 문항은 correct에도 written 필수");
    }

    @Test
    void A_영역의_품사_hint는_인쇄된_글자_문항이_아니다() throws IOException {
        replacePhotos(photo("a1.jpg", "A", "s-1", "DEV", item(1, "정오", "명", "correct", null)));

        assertThat(load().photos().getFirst().items().getFirst().written()).isNull();
    }

    @Test
    void 번호가_1부터_이어지지_않으면_거부() throws IOException {
        itemOf(0, 2).put("no", 4);

        assertRejected("1번 사진(b1.jpg): 문항 번호가 1부터 이어지지 않음(3번 자리에 4)");
    }

    @Test
    void 사진_파일이_없으면_거부() throws IOException {
        writeManifest();
        Files.delete(dir.resolve("c1.jpg"));

        assertThatThrownBy(() -> ManifestLoader.load(dir))
                .isInstanceOf(ManifestException.class)
                .hasMessageContaining("2번 사진(c1.jpg): 파일 없음");
    }

    @Test
    void 모르는_라벨_값은_거부() throws IOException {
        itemOf(0, 0).put("label", "maybe");

        assertRejected("maybe");
    }

    @Test
    void 모르는_칸은_거부() throws IOException {
        itemOf(0, 0).put("note", "x");

        assertRejected("note");
    }

    @Test
    void 영역이_A_D_밖이면_거부() throws IOException {
        photoOf(0).put("section", "E");

        assertRejected("1번 사진(b1.jpg): 영역은 A·B·C·D 중 하나(E)");
    }

    @Test
    void split이_DEV_TEST_밖이면_거부() throws IOException {
        photoOf(0).put("split", "TRAIN");

        assertRejected("TRAIN");
    }

    @Test
    void 같은_학생이_DEV와_TEST에_있으면_거부() throws IOException {
        photoOf(1).put("studentId", "s-1");

        assertRejected("학생 s-1이 DEV와 TEST에 함께 있음");
    }

    @Test
    void 버전_기록의_마지막_버전이_setVersion과_다르면_거부() throws IOException {
        manifest.put("setVersion", 2);

        assertRejected("버전 기록의 마지막 버전(1)이 setVersion(2)과 다름");
    }

    @Test
    void 정답이_비면_거부() throws IOException {
        itemOf(0, 0).put("answer", " ");

        assertRejected("1번 사진(b1.jpg) 1번: 정답 없음");
    }

    @Test
    void 같은_사진_파일이_두_번이면_거부() throws IOException {
        photoOf(1).put("file", "b1.jpg");

        assertRejected("2번 사진(b1.jpg): 같은 파일이 1번 사진에도 있음");
    }

    @Test
    void 사진_확장자가_jpg_jpeg_png가_아니면_거부() throws IOException {
        photoOf(0).put("file", "b1.heic");

        assertRejected("1번 사진(b1.heic): jpg·jpeg·png만");
    }

    @Test
    void 확장자는_대소문자를_가리지_않는다() throws IOException {
        photoOf(0).put("file", "b1.JPEG");

        assertThat(load().photos().getFirst().file()).isEqualTo("b1.JPEG");
    }

    @Test
    void manifest_파일이_없으면_manifest_오류() {
        assertThatThrownBy(() -> ManifestLoader.load(dir))
                .isInstanceOf(ManifestException.class)
                .hasMessageContaining("manifest.json 없음");
    }

    @Test
    void 사진이_없으면_거부() throws IOException {
        replacePhotos();

        assertRejected("사진 없음");
    }

    // --- 도우미 ---

    private EvalManifest load() throws IOException {
        writeManifest();
        return ManifestLoader.load(dir);
    }

    private void assertRejected(String message) throws IOException {
        writeManifest();
        assertThatThrownBy(() -> ManifestLoader.load(dir))
                .isInstanceOf(ManifestException.class)
                .hasMessageContaining(message);
    }

    @SuppressWarnings("unchecked")
    private void writeManifest() throws IOException {
        for (Object p : (List<Object>) manifest.get("photos")) {
            Path photo = dir.resolve((String) ((Map<String, Object>) p).get("file"));
            if (!Files.exists(photo)) {
                Files.write(photo, new byte[] {1});
            }
        }
        Files.writeString(dir.resolve("manifest.json"), JSON.writeValueAsString(manifest));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> photoOf(int index) {
        return (Map<String, Object>) ((List<Object>) manifest.get("photos")).get(index);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> itemOf(int photo, int index) {
        return (Map<String, Object>) ((List<Object>) photoOf(photo).get("items")).get(index);
    }

    @SafeVarargs
    private void replacePhotos(Map<String, Object>... photos) {
        manifest.put("photos", new ArrayList<>(List.of(photos)));
    }

    private static Map<String, Object> revision(int version, int changed, String reason) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("version", version);
        r.put("changedItems", changed);
        r.put("reason", reason);
        return r;
    }

    @SafeVarargs
    private static Map<String, Object> photo(
            String file, String section, String student, String split, Map<String, Object>... items) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("file", file);
        p.put("lessonCode", "L1-B1-01");
        p.put("section", section);
        p.put("studentId", student);
        p.put("split", split);
        p.put("tags", List.of());
        p.put("items", new ArrayList<>(List.of(items)));
        return p;
    }

    private static Map<String, Object> item(int no, String answer, String hint, String label, String written) {
        Map<String, Object> i = new LinkedHashMap<>();
        i.put("no", no);
        i.put("answer", answer);
        i.put("accepted", List.of());
        i.put("hint", hint);
        i.put("label", label);
        i.put("written", written);
        i.put("tags", List.of());
        return i;
    }
}
