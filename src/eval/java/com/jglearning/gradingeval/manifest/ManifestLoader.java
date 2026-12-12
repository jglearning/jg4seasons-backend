package com.jglearning.gradingeval.manifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가셋 폴더의 {@code manifest.json}을 읽고 실행 전에 모두 검사한다. 검사 순서: 형식(모르는 칸·값) → 평가셋 → 사진·문항 → 사진 파일 → 학생 분리 → 확정 표시.
 *
 * <p>문항 번호가 1부터 이어지지 않으면 판정(`Grading.grade`)이 사진 중간에 예외를 던지므로 여기서 먼저 거부한다.
 */
public final class ManifestLoader {

    public static final String FILE_NAME = "manifest.json";

    private static final Set<String> SECTIONS = Set.of("A", "B", "C", "D");

    /** 운영 제출과 같은 형식만. 그 밖의 형식은 축소(ImageIO)나 모델 요청에서 실행 중에 실패 */
    private static final Pattern IMAGE_FILE = Pattern.compile("(?i).+\\.(jpe?g|png)");

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .build();

    private ManifestLoader() {}

    public static EvalManifest load(Path setDir) {
        EvalManifest manifest = parse(setDir.resolve(FILE_NAME));
        checkSet(manifest);
        List<EvalManifest.Photo> photos = manifest.photos();
        Map<String, Integer> firstIndex = new HashMap<>();
        for (int i = 0; i < photos.size(); i++) {
            checkPhoto(i + 1, photos.get(i));
            // 같은 파일이 두 번이면 칸이 지표에 두 번 들어가고, 같은 칸 비교는 모델을 다 부른 뒤에 실패
            Integer first = firstIndex.putIfAbsent(photos.get(i).file(), i + 1);
            if (first != null) {
                throw new ManifestException(at(i + 1, photos.get(i)) + ": 같은 파일이 " + first + "번 사진에도 있음");
            }
        }
        for (int i = 0; i < photos.size(); i++) {
            if (!Files.isRegularFile(setDir.resolve(photos.get(i).file()))) {
                throw new ManifestException(at(i + 1, photos.get(i)) + ": 파일 없음");
            }
        }
        checkStudentSplit(photos);
        if (!manifest.confirmed()) {
            throw new ManifestException("라벨 확정 전(confirmed: false). 사람이 라벨을 확정한 뒤 실행");
        }
        return manifest;
    }

    private static EvalManifest parse(Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            throw new ManifestException("manifest.json 없음: " + file, e);
        } catch (IOException e) {
            throw new ManifestException("manifest를 읽지 못함: " + file, e);
        }
        try {
            return JSON.readValue(bytes, EvalManifest.class);
        } catch (JacksonException e) {
            String path = e.getPathReference();
            String where = path == null || path.isEmpty() ? "" : " (위치 " + path + ")";
            throw new ManifestException("manifest 형식 오류: " + e.getOriginalMessage() + where, e);
        }
    }

    private static void checkSet(EvalManifest manifest) {
        if (isBlank(manifest.setName())) {
            throw new ManifestException("setName 없음");
        }
        if (manifest.setVersion() < 1) {
            throw new ManifestException("setVersion은 1 이상(" + manifest.setVersion() + ")");
        }
        if (manifest.revisions().isEmpty()) {
            throw new ManifestException("버전 기록(revisions) 없음");
        }
        int last = manifest.revisions().getLast().version();
        if (last != manifest.setVersion()) {
            throw new ManifestException("버전 기록의 마지막 버전(" + last + ")이 setVersion(" + manifest.setVersion() + ")과 다름");
        }
        if (manifest.photos().isEmpty()) {
            throw new ManifestException("사진 없음");
        }
    }

    private static void checkPhoto(int index, EvalManifest.Photo photo) {
        if (isBlank(photo.file())) {
            throw new ManifestException(index + "번 사진: file 없음");
        }
        String at = at(index, photo);
        if (!IMAGE_FILE.matcher(photo.file()).matches()) {
            throw new ManifestException(at + ": jpg·jpeg·png만");
        }
        if (photo.section() == null || !SECTIONS.contains(photo.section())) {
            throw new ManifestException(at + ": 영역은 A·B·C·D 중 하나(" + photo.section() + ")");
        }
        if (isBlank(photo.lessonCode())) {
            throw new ManifestException(at + ": lessonCode 없음");
        }
        if (isBlank(photo.studentId())) {
            throw new ManifestException(at + ": studentId 없음");
        }
        if (photo.split() == null) {
            throw new ManifestException(at + ": split 없음");
        }
        if (photo.items().isEmpty()) {
            throw new ManifestException(at + ": 문항 없음");
        }
        List<EvalManifest.Item> items = photo.items();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).no() != i + 1) {
                throw new ManifestException(at + ": 문항 번호가 1부터 이어지지 않음(" + (i + 1) + "번 자리에 "
                        + items.get(i).no() + ")");
            }
        }
        for (EvalManifest.Item item : items) {
            checkItem(at + " " + item.no() + "번", photo.section(), item);
        }
    }

    private static void checkItem(String at, String section, EvalManifest.Item item) {
        if (isBlank(item.answer())) {
            throw new ManifestException(at + ": 정답 없음");
        }
        if (item.label() == null) {
            throw new ManifestException(at + ": label 없음");
        }
        boolean hasWritten = !isBlank(item.written());
        switch (item.label()) {
            case WRONG -> {
                if (!hasWritten) {
                    throw new ManifestException(at + ": wrong에는 written 필수");
                }
            }
            case CORRECT -> {
                if (!hasWritten && item.printedHint(section)) {
                    throw new ManifestException(at + ": 인쇄된 글자가 있는 문항은 correct에도 written 필수(학생이 실제로 쓴 부분)");
                }
            }
            case BLANK, ILLEGIBLE -> {
                if (hasWritten) {
                    throw new ManifestException(
                            at + ": " + item.label().name().toLowerCase(Locale.ROOT) + "에는 written을 쓰지 않음");
                }
            }
        }
    }

    private static void checkStudentSplit(List<EvalManifest.Photo> photos) {
        Map<String, Set<Split>> splits = new HashMap<>();
        for (EvalManifest.Photo photo : photos) {
            splits.computeIfAbsent(photo.studentId(), k -> EnumSet.noneOf(Split.class))
                    .add(photo.split());
        }
        splits.forEach((student, set) -> {
            if (set.size() > 1) {
                throw new ManifestException("학생 " + student + "이 DEV와 TEST에 함께 있음(학생 단위로 나눔)");
            }
        });
    }

    private static String at(int index, EvalManifest.Photo photo) {
        return index + "번 사진(" + photo.file() + ")";
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
