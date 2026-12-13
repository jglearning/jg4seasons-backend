package com.jglearning.jg4seasons.content.importer;

import com.jglearning.jg4seasons.content.api.PassageVoices;
import com.jglearning.jg4seasons.content.api.WordTestHints;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 회차 하나의 import 입력(ADR 0027). 콘텐츠 스크립트가 원고와 음원 길이로 만든다.
 *
 * <p>생성자가 DB에 넣기 전에 알 수 있는 것을 모두 검사한다: 번호가 1부터 이어지는지, 지문마다 목소리 4개인지, 트랙의 문장 길이 수가 문장 수와 같은지, 파일 키가 S3 키
 * 규칙과 같은지, 칸 길이가 DB 한도 안인지. 문장 시각(간격)은 {@link PassageTimings}가 검사한다. 위반하면 IllegalArgumentException.
 *
 * <p>wordTests(단어시험 문항)는 선택 칸이다. 없으면(null) 그 회차 문항을 건드리지 않고, 있으면 그 회차 모든 영역의 전체 목록이다(영역마다 번호 1부터).
 */
public record LessonManifest(String code, List<Passage> passages, List<Word> words, List<WordTestItem> wordTests) {

    /** 레벨 1~4는 L1~L4, 블랙은 K. 회차는 두 자리 번호이거나 블랙 보충 S1~S4 */
    private static final Pattern CODE = Pattern.compile("^(?:L[1-4]|K)-B[1-4]-(?:\\d{2}|S[1-4])$");

    public static final List<String> VOICES = PassageVoices.ALL;
    /** 단어·예문 음원은 미국 여자 하나(ADR 0027) */
    public static final String WORD_VOICE = "us_w";

    /** 품사. 어휘책에 대명사·감탄사가 있다(ADR 0027 결정 6) */
    private static final Set<String> POS = Set.of("n", "v", "adj", "adv", "prep", "conj", "pron", "interj", "phr");

    /** 회차 단어 수 상한: word.sort_order·word_study 칸이 TINYINT(DB 오류 대신 manifest에서 알린다) */
    static final int WORDS_MAX = 127;

    /** 단어 출처(ADR 0029): book 어휘책 단어·숙어, extra 어휘책에 없는 회차 어휘. 없으면 거부(옛 manifest가 book으로 들어가지 않게) */
    private static final Set<String> SOURCES = Set.of("book", "extra");

    /** 단어 음원 키의 음원 번호. 단어 순서(no)와 따로다 — 음원은 회차 어휘 번호로 만들었고 단어 순서는 어휘책(교재) 순서다 */
    private static final Pattern WORD_AUDIO_NO = Pattern.compile("_w(\\d{2,3})_us_w\\.mp3$");

    // DB 칸 길이(문자 수)
    static final int PASSAGE_TITLE_MAX = 120;
    static final int SENTENCE_MAX = 800;
    static final int SPEAKER_MAX = 20;
    static final int ENGLISH_MAX = 50;
    static final int KOREAN_MAX = 100;
    static final int EXAMPLE_MAX = 300;
    static final int TEST_PROMPT_MAX = 200;
    static final int TEST_ANSWER_MAX = 100;
    static final int TEST_HINT_MAX = 50;

    /** 단어시험 영역(V12 CHECK). A 뜻 쓰기 / B 철자 쓰기 / C 짧은 글 빈칸 / D 파생어 쓰기 */
    private static final List<String> TEST_SECTIONS = List.of("A", "B", "C", "D");

    /** 채점 정규화(SpellingJudge)가 지우는 폭 없는 문자와 NBSP. hint에 있으면 검사와 채점이 글자 수를 다르게 센다 */
    private static final Pattern HINT_INVISIBLE = Pattern.compile("[\\u200B\\u200C\\u200D\\u2060\\uFEFF\\u00A0]");

    public LessonManifest {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("회차 코드 형식이 다르다: " + code);
        }
        String where = code;
        passages = list(where, "passages", passages);
        words = list(where, "words", words);
        if (wordTests != null) {
            wordTests = list(where, "wordTests", wordTests);
            checkWordTestNumbers(where, wordTests);
        }
        if (passages.isEmpty()) {
            throw new IllegalArgumentException(where + ": 지문이 없다");
        }
        for (int i = 0; i < passages.size(); i++) {
            Passage passage = passages.get(i);
            if (passage.no() != i + 1) {
                throw new IllegalArgumentException(
                        where + ": 지문 번호가 1부터 이어지지 않는다(" + (i + 1) + "번째가 " + passage.no() + ")");
            }
            for (Track track : passage.tracks()) {
                expectKey(
                        where + " 지문 " + passage.no(), track.fileKey(), passageKey(code, passage.no(), track.voice()));
            }
        }
        if (words.size() > WORDS_MAX) {
            throw new IllegalArgumentException(where + ": 단어 " + words.size() + "개 > " + WORDS_MAX);
        }
        Set<Integer> audioNos = new HashSet<>();
        boolean extraSeen = false;
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            if (word.no() != i + 1) {
                throw new IllegalArgumentException(
                        where + ": 단어 번호가 1부터 이어지지 않는다(" + (i + 1) + "번째가 " + word.no() + ")");
            }
            // 교재 순서: 어휘책 단어·숙어 → 어휘책에 없는 회차 어휘(ADR 0027 결정 6). 어긋나면 스크립트가 출처를 잘못 붙인 것
            if ("extra".equals(word.source())) {
                extraSeen = true;
            } else if (extraSeen) {
                throw new IllegalArgumentException(where + " 단어 " + word.no() + ": 어휘책 단어(book)가 추가 어휘(extra) 뒤에 있다");
            }
            Integer audioNo = word.audioNo();
            if (audioNo == null) {
                continue;
            }
            String at = where + " 단어 " + word.no();
            expectKey(at, word.track().fileKey(), wordKey(code, audioNo, false));
            if (word.exampleTrack() != null) {
                expectKey(at, word.exampleTrack().fileKey(), wordKey(code, audioNo, true));
            }
            if (!audioNos.add(audioNo)) {
                throw new IllegalArgumentException(at + ": 음원 번호 " + audioNo + "가 다른 단어와 겹친다");
            }
        }
    }

    /** 영역마다 번호가 나온 순서대로 1부터 이어진다(겹침·빠짐 거부) */
    private static void checkWordTestNumbers(String where, List<WordTestItem> items) {
        Map<String, Integer> next = new HashMap<>();
        for (WordTestItem item : items) {
            int expected = next.merge(item.section(), 1, Integer::sum);
            if (item.no() != expected) {
                throw new IllegalArgumentException(where + " 단어시험 " + item.section() + " " + expected + "번째 문항의 번호가 "
                        + item.no() + "다(영역마다 1부터 이어져야 한다)");
            }
        }
    }

    /** {@code audio/{code}/{code}_p{n}_{voice}.mp3} */
    public static String passageKey(String code, int passageNo, String voice) {
        return "audio/" + code + "/" + code + "_p" + passageNo + "_" + voice + ".mp3";
    }

    /** {@code audio/{code}/{code}_w{nn}_us_w.mp3}, 예문은 {@code _w{nn}_ex_us_w.mp3}. nn은 음원 번호 */
    public static String wordKey(String code, int audioNo, boolean example) {
        return "audio/" + code + "/" + code + "_w" + "%02d".formatted(audioNo) + (example ? "_ex_" : "_") + WORD_VOICE
                + ".mp3";
    }

    public record Passage(int no, String title, int wordCount, List<Sentence> sentences, List<Track> tracks) {
        public Passage {
            String where = "지문 " + no;
            text(where, "title", title, PASSAGE_TITLE_MAX);
            if (wordCount <= 0) {
                throw new IllegalArgumentException(where + ": 단어 수는 0보다 커야 한다: " + wordCount);
            }
            sentences = list(where, "sentences", sentences);
            tracks = list(where, "tracks", tracks);
            if (sentences.isEmpty()) {
                throw new IllegalArgumentException(where + ": 문장이 없다");
            }
            // 문장·트랙의 칸은 여기서 검사한다(오류 메시지에 지문 번호를 넣으려고)
            for (int i = 0; i < sentences.size(); i++) {
                Sentence sentence = sentences.get(i);
                if (sentence.no() != i + 1) {
                    throw new IllegalArgumentException(
                            where + ": 문장 번호가 1부터 이어지지 않는다(" + (i + 1) + "번째가 " + sentence.no() + ")");
                }
                String at = where + " 문장 " + sentence.no();
                text(at, "text", sentence.text(), SENTENCE_MAX);
                if (sentence.speaker() != null) {
                    text(at, "speaker", sentence.speaker(), SPEAKER_MAX);
                }
            }
            List<String> voices =
                    tracks.stream().map(t -> String.valueOf(t.voice())).sorted().toList();
            if (!voices.equals(VOICES.stream().sorted().toList())) {
                throw new IllegalArgumentException(where + ": 목소리는 " + VOICES + " 하나씩이어야 한다: " + voices);
            }
            for (Track track : tracks) {
                String at = where + " " + track.voice();
                text(at, "fileKey", track.fileKey(), Integer.MAX_VALUE);
                positive(at, track.durationMs());
                List<Integer> sentenceMs = list(at, "sentenceMs", track.sentenceMs());
                if (sentenceMs.size() != sentences.size()) {
                    throw new IllegalArgumentException(
                            at + ": 문장 길이 " + sentenceMs.size() + "개, 문장 " + sentences.size() + "개");
                }
                // 여백 없는 옛 manifest를 받으면 옛 시각이 다시 들어간다(ADR 0046). 상한은 PassageTimings가 본다
                if (track.leadMs() == null || track.tailMs() == null) {
                    throw new IllegalArgumentException(at + ": 앞뒤 여백(leadMs·tailMs)이 없다 — 여백 표로 manifest를 다시 만들어야 한다");
                }
                if (track.leadMs() < 0 || track.tailMs() < 0) {
                    throw new IllegalArgumentException(
                            at + ": 앞뒤 여백은 0 이상이어야 한다: " + track.leadMs() + ", " + track.tailMs());
                }
            }
        }
    }

    /** speaker는 대화문의 화자, 내레이션이면 null. 칸 검사는 {@link Passage}가 한다 */
    public record Sentence(int no, String text, String speaker) {}

    /**
     * 지문 트랙 하나(목소리 하나). sentenceMs는 문장 파일마다의 길이, leadMs·tailMs는 지문 음원의 앞뒤 여백(ADR 0046, 필수 — 없으면 null로 받아 {@link Passage}가
     * 거부). 칸 검사는 {@link Passage}가 한다
     */
    public record Track(
            String voice, String fileKey, int durationMs, List<Integer> sentenceMs, Integer leadMs, Integer tailMs) {
        public Track {
            sentenceMs = sentenceMs == null ? null : Collections.unmodifiableList(new ArrayList<>(sentenceMs));
        }
    }

    public record Word(
            int no,
            String english,
            String source,
            String pos,
            String korean,
            String exampleEn,
            String exampleKo,
            Audio track,
            Audio exampleTrack) {
        public Word {
            String where = "단어 " + no;
            text(where, "english", english, ENGLISH_MAX);
            if (source == null || !SOURCES.contains(source)) {
                throw new IllegalArgumentException(where + ": 모르는 source: " + source);
            }
            if (pos == null || !POS.contains(pos)) {
                throw new IllegalArgumentException(where + ": 모르는 품사: " + pos);
            }
            text(where, "korean", korean, KOREAN_MAX);
            text(where, "exampleEn", exampleEn, EXAMPLE_MAX);
            // 어휘책에만 있는 단어는 예문 해석·음원이 없다(ADR 0027 결정 6)
            if (exampleKo != null) {
                text(where, "exampleKo", exampleKo, EXAMPLE_MAX);
            }
            // 추가 어휘는 녹음 자료의 회차 어휘에서만 온다 — 단어·예문 음원과 예문 해석이 늘 있다(ADR 0029)
            if ("extra".equals(source) && (track == null || exampleTrack == null || exampleKo == null)) {
                throw new IllegalArgumentException(where + ": 추가 어휘(extra)인데 단어·예문 음원이나 예문 해석이 없다");
            }
            // 예문 음원은 단어 음원이 있을 때만. 단어 음원만 있는 것은 허용(새 어휘책 판은 단어만 녹음, 이슈 #88)
            if (exampleTrack != null && track == null) {
                throw new IllegalArgumentException(where + ": 단어 음원 없이 예문 음원만 있다");
            }
            if (track != null) {
                positive(where, track.durationMs());
                if (exampleTrack != null) {
                    positive(where, exampleTrack.durationMs());
                }
                if (track.fileKey() == null
                        || !WORD_AUDIO_NO.matcher(track.fileKey()).find()) {
                    throw new IllegalArgumentException(where + ": 단어 음원 키 형식이 다르다: " + track.fileKey());
                }
            }
        }

        /** 음원 번호(키의 w{nn}). 음원이 없으면 null */
        public Integer audioNo() {
            if (track == null) {
                return null;
            }
            Matcher m = WORD_AUDIO_NO.matcher(track.fileKey());
            if (!m.find()) {
                throw new IllegalStateException("단어 음원 키 형식이 다르다: " + track.fileKey());
            }
            return Integer.parseInt(m.group(1));
        }
    }

    /** 단어·예문 음원 */
    public record Audio(String fileKey, int durationMs) {}

    /**
     * 단어시험 문항 하나. 정답은 이 answer로 채점한다(word와 따로 — 문항 순서가 단어 목록과 다르고 C·D 정답은 word에 없다).
     *
     * @param hint 영역마다 뜻이 다르다. A 품사(명), B 인쇄된 첫 글자(a, j… t…), C 없음, D 첫 글자와 뜻·품사(a (사과들 · 명)). 허용 모양은
     *     {@link WordTestHints}. 없으면 null
     * @param accepted 허용 답(두 철자가 모두 표준인 말 등), 없으면 빈 목록
     */
    public record WordTestItem(
            String section, int no, String prompt, String answer, String hint, List<String> accepted) {
        public WordTestItem {
            String where = "단어시험 " + section + " " + no;
            if (section == null || !TEST_SECTIONS.contains(section)) {
                throw new IllegalArgumentException(where + ": 모르는 영역: " + section);
            }
            if (no < 1) {
                throw new IllegalArgumentException(where + ": 번호는 1부터");
            }
            text(where, "prompt", prompt, TEST_PROMPT_MAX);
            text(where, "answer", answer, TEST_ANSWER_MAX);
            if (hint != null) {
                text(where, "hint", hint, TEST_HINT_MAX);
                if (HINT_INVISIBLE.matcher(hint).find()) {
                    throw new IllegalArgumentException(where + ": hint에 보이지 않는 문자가 있다");
                }
            }
            // 영역별 hint 모양(ADR 0053). 판정이 이 모양에서 인쇄된 첫 글자를 꺼내므로 모르는 모양이 들어오면 맞게 쓴 학생이 틀림이 된다
            WordTestHints.problem(section, hint, answer).ifPresent(problem -> {
                throw new IllegalArgumentException(where + ": " + problem);
            });
            accepted = accepted == null ? List.of() : list(where, "accepted", accepted);
            Set<String> seen = new HashSet<>();
            for (String text : accepted) {
                text(where, "accepted", text, TEST_ANSWER_MAX);
                if (text.equals(answer) || !seen.add(text)) {
                    throw new IllegalArgumentException(where + ": 허용 답이 정답이나 다른 허용 답과 같다: " + text);
                }
            }
            // 뜻 쓰기 판정은 짝 안 맞는 괄호를 풀지 않아 맞게 쓴 답도 늘 확인 필요가 된다(ADR 0053). 잘린 자료를 여기서 막음
            if (section.equals("A")) {
                balancedParens(where, "answer", answer);
                for (String text : accepted) {
                    balancedParens(where, "accepted", text);
                }
            }
        }
    }

    /** 여는 괄호 없이 닫는 괄호가 나오거나 끝까지 닫히지 않으면 거부. 괄호 안 쉼표·겹친 괄호는 허용 */
    private static void balancedParens(String where, String field, String value) {
        int depth = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                break;
            }
        }
        if (depth != 0) {
            throw new IllegalArgumentException(where + ": " + field + " 괄호 짝이 맞지 않는다: " + value);
        }
    }

    private static void text(String where, String field, String value, int max) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(where + ": " + field + "이(가) 비었다");
        }
        // MySQL VARCHAR는 문자(코드 포인트) 수로 센다
        int length = value.codePointCount(0, value.length());
        if (length > max) {
            throw new IllegalArgumentException(where + ": " + field + " " + length + "자, 한도 " + max + "자");
        }
    }

    private static void positive(String where, int durationMs) {
        if (durationMs <= 0) {
            throw new IllegalArgumentException(where + ": 음원 길이는 0보다 커야 한다: " + durationMs);
        }
    }

    private static <T> List<T> list(String where, String field, List<T> value) {
        if (value == null || value.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(where + ": " + field + "이(가) 없거나 빈 항목이 있다");
        }
        return List.copyOf(value);
    }

    private static void expectKey(String where, String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException(where + ": 파일 키가 " + expected + "이어야 한다: " + actual);
        }
    }
}
