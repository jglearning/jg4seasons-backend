package com.jglearning.gradingeval.manifest;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 답 칸에 인쇄된 글자가 있는 문항(학생이 그 뒤에 이어 씀). B 첫 글자({@code g})·숙어 낱말별 첫 글자({@code b… a… f…}), D 첫 글자와 뜻({@code i (중요성 ·
 * 명)}). A의 품사({@code 명})는 답 칸에 인쇄된 글자가 아니라서 제외.
 */
public final class PrintedHint {

    private static final Pattern LETTER = Pattern.compile("([A-Za-z])(\\s.*)?");

    private PrintedHint() {}

    public static boolean isPrinted(String section, String hint) {
        if (hint == null || !("B".equals(section) || "D".equals(section))) {
            return false;
        }
        String h = hint.strip();
        return LETTER.matcher(h).matches() || h.contains("…");
    }

    /** 인쇄된 한 글자(소문자). 숙어 낱말별 첫 글자처럼 한 글자가 아니면 빈 값 */
    public static Optional<String> letter(String section, String hint) {
        if (!isPrinted(section, hint)) {
            return Optional.empty();
        }
        var m = LETTER.matcher(hint.strip());
        return m.matches() ? Optional.of(m.group(1).toLowerCase(Locale.ROOT)) : Optional.empty();
    }
}
