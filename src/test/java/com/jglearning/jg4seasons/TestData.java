package com.jglearning.jg4seasons;

import com.jglearning.jg4seasons.infra.audit.AuditActor;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * 통합 테스트용 데이터 넣기. 테스트 클래스는 @Transactional로 되돌리거나, 커밋이 필요하면 직접 지운다.
 *
 * <p>가입 코드·slug는 실행마다 겹치지 않게 만든다(테스트 컨텍스트와 DB를 공유한다).
 */
public final class TestData {

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final JdbcTemplate jdbc;

    public TestData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 영숫자 8자, 실행 안에서 겹치지 않음. 'T'로 시작해 개발 시드 코드(G7KM2XP4)와 겹치지 않는다 */
    public static String uniqueAccessCode() {
        StringBuilder code = new StringBuilder("T");
        for (int i = 0; i < 7; i++) {
            code.append(ALPHANUMERIC.charAt(ThreadLocalRandom.current().nextInt(ALPHANUMERIC.length())));
        }
        return code.toString();
    }

    private static final String ALPHANUMERIC = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public long academy(String name) {
        return insert(
                "insert into academy (name, slug, status) values (?, ?, 'active')",
                name,
                "t" + SEQ.incrementAndGet() + "-" + System.nanoTime());
    }

    public long bookId(String code) {
        return Objects.requireNonNull(jdbc.queryForObject("select id from book where code = ?", Long.class, code));
    }

    public long clazz(long academyId, String bookCode, String name, String accessCode, String status) {
        return insert(
                "insert into `class` (academy_id, book_id, name, start_date, weekdays, access_code,"
                        + " code_issued_at, allow_future_lessons, status) values (?, ?, ?, ?, '0101000', ?, ?, false, ?)",
                academyId,
                bookId(bookCode),
                name,
                LocalDate.of(2026, 11, 1),
                accessCode,
                LocalDateTime.of(2026, 11, 1, 0, 0),
                status);
    }

    /** 반 목록 순서 값을 직접 정한다(clazz로 넣은 반은 0) */
    public void sortOrder(long classId, int value) {
        jdbc.update("update `class` set sort_order = ? where id = ?", value, classId);
    }

    public int sortOrderOf(long classId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("select sort_order from `class` where id = ?", Integer.class, classId));
    }

    public long student(long academyId, String name) {
        return insert(
                "insert into `user` (academy_id, role, name, status) values (?, 'student', ?, 'active')",
                academyId,
                name);
    }

    /** 미리보기 학생(role preview_student, ADR 0047). 반 소속(class_preview)은 따로 */
    public long previewStudent(long academyId) {
        return insert(
                "insert into `user` (academy_id, role, name, status) values (?, 'preview_student', '미리보기 학생', 'active')",
                academyId);
    }

    /** 교사·관리자 사용자. role은 'teacher' 또는 'admin' */
    public long staff(long academyId, String name, String role) {
        return insert(
                "insert into `user` (academy_id, role, name, status) values (?, ?, ?, 'active')",
                academyId,
                role,
                name);
    }

    /** 감사 행위자를 받는 api(clazz 반·담당 교사, ADR 0056)를 직접 부르는 테스트용: 그 학원 관리자를 만들어 행위자로 */
    public AuditActor adminActor(long academyId) {
        return AuditActor.admin(staff(academyId, "감사 관리자", "admin"));
    }

    /** 운영자(superadmin, 학원 없음 — ADR 0032) */
    public long operator(String name) {
        return insert(
                "insert into `user` (academy_id, role, name, status) values (null, 'superadmin', ?, 'active')", name);
    }

    public void assignTeacher(long classId, long teacherId) {
        jdbc.update("insert into class_teacher (class_id, user_id) values (?, ?)", classId, teacherId);
    }

    public void enroll(long classId, long studentId) {
        jdbc.update(
                "insert into enrollment (class_id, student_id, joined_at) values (?, ?, ?)",
                classId,
                studentId,
                LocalDate.of(2026, 11, 1));
    }

    public long lessonId(String code) {
        return Objects.requireNonNull(jdbc.queryForObject("select id from lesson where code = ?", Long.class, code));
    }

    /** 진도표 한 행. status: scheduled · done · cancelled */
    public void session(long classId, int seq, String lessonCode, LocalDate date, String status) {
        jdbc.update(
                "insert into class_session (class_id, seq, lesson_id, scheduled_date, status) values (?, ?, ?, ?, ?)",
                classId,
                seq,
                lessonId(lessonCode),
                date,
                status);
    }

    /** 문장 길이와 문장 사이 간격. 첫 문장 시각 = [0, 3000] */
    public static final int SENTENCE_MS = 3000;

    public static final int GAP_MS = 500;

    /**
     * 회차 내용: 지문 passages개 × 문장 sentencesPerPassage개(직접 지은 문장 — 교재 지문 아님), 목소리마다 지문 트랙과 정확한 문장 시각(ADR-27). 목소리끼리
     * 길이가 같다. 반환: "p1:us_w" → trackId
     */
    public Map<String, Long> lessonContent(
            String lessonCode, int passages, int sentencesPerPassage, List<String> voices) {
        long lessonId = lessonId(lessonCode);
        Map<String, Long> tracks = new LinkedHashMap<>();
        for (int p = 1; p <= passages; p++) {
            long passageId = insert(
                    "insert into passage (lesson_id, no, title, word_count) values (?, ?, ?, ?)",
                    lessonId,
                    p,
                    "Made-up Passage " + p,
                    100 + p);
            List<Long> sentenceIds = new ArrayList<>();
            for (int s = 1; s <= sentencesPerPassage; s++) {
                sentenceIds.add(insert(
                        "insert into sentence (passage_id, no, text, speaker) values (?, ?, ?, ?)",
                        passageId,
                        s,
                        "Passage " + p + " sentence " + s + " is a made-up line.",
                        s == 2 ? "A" : null));
            }
            int passageMs = sentencesPerPassage * SENTENCE_MS + (sentencesPerPassage - 1) * GAP_MS;
            for (int i = 0; i < voices.size(); i++) {
                String voice = voices.get(i);
                long trackId = insert(
                        "insert into track (lesson_id, passage_id, kind, variant, file_key, duration_ms, sort_order)"
                                + " values (?, ?, 'passage', ?, ?, ?, ?)",
                        lessonId,
                        passageId,
                        "p" + p + ":" + voice,
                        "audio/" + lessonCode + "/" + lessonCode + "_p" + p + "_" + voice + ".mp3",
                        passageMs,
                        p * 10 + i);
                tracks.put("p" + p + ":" + voice, trackId);
                for (int s = 0; s < sentencesPerPassage; s++) {
                    int start = s * (SENTENCE_MS + GAP_MS);
                    jdbc.update(
                            "insert into sentence_timing (sentence_id, track_id, start_ms, end_ms) values (?, ?, ?, ?)",
                            sentenceIds.get(s),
                            trackId,
                            start,
                            start + SENTENCE_MS);
                }
            }
        }
        return tracks;
    }

    /**
     * 회차 내용 — 목소리마다 문장 시각(과 음원 길이)이 다른 지문. timingsByVoice: 목소리 → 문장 시작·끝을 차례로(s0, e0, s1, e1, …), 음원 길이 = 마지막
     * 끝. 문장 수는 모든 목소리가 같아야 한다. 맵의 순서가 트랙 순서(sort_order)다. 반환: "p1:us_w" → trackId
     */
    public Map<String, Long> lessonContent(
            String lessonCode, int passages, LinkedHashMap<String, int[]> timingsByVoice) {
        long lessonId = lessonId(lessonCode);
        int sentenceCount = timingsByVoice.values().iterator().next().length / 2;
        Map<String, Long> tracks = new LinkedHashMap<>();
        for (int p = 1; p <= passages; p++) {
            long passageId = insert(
                    "insert into passage (lesson_id, no, title, word_count) values (?, ?, ?, ?)",
                    lessonId,
                    p,
                    "Made-up Passage " + p,
                    100 + p);
            List<Long> sentenceIds = new ArrayList<>();
            for (int s = 1; s <= sentenceCount; s++) {
                sentenceIds.add(insert(
                        "insert into sentence (passage_id, no, text, speaker) values (?, ?, ?, ?)",
                        passageId,
                        s,
                        "Passage " + p + " sentence " + s + " is a made-up line.",
                        null));
            }
            int order = 0;
            for (Map.Entry<String, int[]> entry : timingsByVoice.entrySet()) {
                String voice = entry.getKey();
                int[] bounds = entry.getValue();
                if (bounds.length != sentenceCount * 2) {
                    throw new IllegalArgumentException("문장 수는 모든 목소리가 같아야 한다: " + voice);
                }
                long trackId = insert(
                        "insert into track (lesson_id, passage_id, kind, variant, file_key, duration_ms, sort_order)"
                                + " values (?, ?, 'passage', ?, ?, ?, ?)",
                        lessonId,
                        passageId,
                        "p" + p + ":" + voice,
                        "audio/" + lessonCode + "/" + lessonCode + "_p" + p + "_" + voice + ".mp3",
                        bounds[bounds.length - 1],
                        p * 10 + order++);
                tracks.put("p" + p + ":" + voice, trackId);
                for (int s = 0; s < sentenceCount; s++) {
                    jdbc.update(
                            "insert into sentence_timing (sentence_id, track_id, start_ms, end_ms) values (?, ?, ?, ?)",
                            sentenceIds.get(s),
                            trackId,
                            bounds[s * 2],
                            bounds[s * 2 + 1]);
                }
            }
        }
        return tracks;
    }

    /** 회차 단어 count개(지문 1에 붙임). lessonContent 다음에 부른다 */
    public void words(String lessonCode, int count) {
        long lessonId = lessonId(lessonCode);
        long passageId = Objects.requireNonNull(
                jdbc.queryForObject("select id from passage where lesson_id = ? and no = 1", Long.class, lessonId));
        for (int i = 1; i <= count; i++) {
            jdbc.update(
                    "insert into word (lesson_id, passage_id, sort_order, english, source, korean, pos, example_en,"
                            + " example_ko) values (?, ?, ?, ?, 'book', ?, 'n', ?, ?)",
                    lessonId,
                    passageId,
                    i,
                    "word" + i,
                    "단어" + i,
                    "A made-up example " + i + ".",
                    "지어낸 예문 " + i);
        }
    }

    /**
     * 실제 자료 모양의 단어 하나(ADR 0027·0029): 지문 연결 없음. withAudio면 단어·예문 트랙(`w{nn}:us_w`, 900·2400ms)과 예문 해석이 있고, 아니면 셋 다
     * NULL(어휘책에만 있는 단어). 지어낸 단어만 쓴다
     */
    public void word(String lessonCode, int sortOrder, String english, String source, String pos, boolean withAudio) {
        long lessonId = lessonId(lessonCode);
        Long trackId = null;
        Long exampleTrackId = null;
        if (withAudio) {
            String no = String.format("%02d", sortOrder);
            trackId = wordTrack(
                    lessonId, "word", "w" + no + ":us_w", lessonCode + "/" + lessonCode + "_w" + no + "_us_w.mp3", 900);
            exampleTrackId = wordTrack(
                    lessonId,
                    "word_example",
                    "w" + no + ":us_w",
                    lessonCode + "/" + lessonCode + "_w" + no + "_ex_us_w.mp3",
                    2400);
        }
        jdbc.update(
                "insert into word (lesson_id, passage_id, sort_order, english, source, korean, pos, example_en,"
                        + " example_ko, track_id, example_track_id) values (?, null, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                lessonId,
                sortOrder,
                english,
                source,
                english + " 뜻",
                pos,
                "A made-up line with " + english + ".",
                withAudio ? "지어낸 예문 " + sortOrder : null,
                trackId,
                exampleTrackId);
    }

    private long wordTrack(long lessonId, String kind, String variant, String path, int durationMs) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(
                            "insert into track (lesson_id, passage_id, kind, variant, file_key, duration_ms, sort_order)"
                                    + " values (?, null, ?, ?, ?, ?, 0)",
                            Statement.RETURN_GENERATED_KEYS);
                    ps.setLong(1, lessonId);
                    ps.setString(2, kind);
                    ps.setString(3, variant);
                    ps.setString(4, "audio/" + path);
                    ps.setInt(5, durationMs);
                    return ps;
                },
                key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    public void leave(long classId, long studentId) {
        jdbc.update(
                "update enrollment set left_at = ? where class_id = ? and student_id = ?",
                LocalDate.of(2026, 11, 2),
                classId,
                studentId);
    }

    /** 학원이 교재 사용권을 적용하게 한다(연계 학원, ADR 0031). 기본은 적용 안 함(직영) */
    public void enforceLicenses(long academyId) {
        jdbc.update("update academy set license_enforced = true where id = ?", academyId);
    }

    /** 학원·권 사용권(시작일·종료일 포함, 학생 수) */
    public long license(long academyId, String bookCode, LocalDate start, LocalDate end, int seats) {
        return insert(
                "insert into book_license (academy_id, book_id, start_date, end_date, seats) values (?, ?, ?, ?, ?)",
                academyId,
                bookId(bookCode),
                start,
                end,
                seats);
    }

    private long insert(String sql, Object... args) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
                    for (int i = 0; i < args.length; i++) {
                        ps.setObject(i + 1, args[i]);
                    }
                    return ps;
                },
                keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
