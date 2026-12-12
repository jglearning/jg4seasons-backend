package com.jglearning.gradingeval.manifest;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 평가셋 하나(폴더 = 버전): 사진마다 문항 정답 스냅숏과 사람이 확정한 라벨. 검사는 {@link ManifestLoader}.
 *
 * @param confirmed 라벨 확정 표시. false면 실행 거부
 * @param revisions 버전 기록. 마지막 버전 = setVersion
 */
public record EvalManifest(
        String setName, int setVersion, boolean confirmed, List<Revision> revisions, List<Photo> photos) {

    public EvalManifest {
        revisions = copy(revisions);
        photos = copy(photos);
    }

    /** 라벨을 고쳐 버전을 올린 기록 */
    public record Revision(int version, int changedItems, String reason) {}

    /**
     * 사진 한 장 = 한 영역 시험지 한 쪽.
     *
     * @param tags 자유 문자열. 실행기는 해석하지 않고 결과 표에 그대로
     */
    public record Photo(
            String file,
            String lessonCode,
            String section,
            String studentId,
            Split split,
            List<String> tags,
            List<Item> items) {

        public Photo {
            tags = copy(tags);
            items = copy(items);
        }

        /** 판정(`Grading.grade`)에 넘길 문항. id = 번호, prompt는 판정에 쓰지 않아 빈 문자열 */
        public List<WordTestItem> toWordTestItems() {
            return items.stream()
                    .map(i -> new WordTestItem(i.no(), i.no(), "", i.answer(), i.hint(), i.accepted()))
                    .toList();
        }
    }

    /**
     * 문항 하나.
     *
     * @param hint 시험지에 인쇄된 hint(영역마다 뜻이 다름 — {@link WordTestItem}). 없으면 null
     * @param written 학생이 쓴 글자(사람이 본 것). wrong·인쇄된 글자 문항은 필수, correct는 비면 정답과 같다고 봄, blank·illegible은 없음
     */
    public record Item(
            int no, String answer, List<String> accepted, String hint, Label label, String written, List<String> tags) {

        /** B 인쇄된 첫 글자(g)·숙어 낱말별 첫 글자(b… a… f…), D 첫 글자와 뜻(i (중요성 · 명)). A 품사(명)는 답 칸에 인쇄된 글자가 아님 */
        private static final Pattern PRINTED_LETTER = Pattern.compile("[A-Za-z](\\s.*)?");

        public Item {
            accepted = copy(accepted);
            tags = copy(tags);
        }

        /** 답 칸에 글자가 인쇄돼 있어 학생이 그 뒤에 이어 쓰는 문항인지(B·D) */
        public boolean printedHint(String section) {
            if (hint == null || !("B".equals(section) || "D".equals(section))) {
                return false;
            }
            String h = hint.strip();
            return PRINTED_LETTER.matcher(h).matches() || h.contains("…");
        }
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }
}
