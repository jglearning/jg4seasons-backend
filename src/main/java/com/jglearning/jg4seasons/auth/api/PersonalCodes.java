package com.jglearning.jg4seasons.auth.api;

import java.util.regex.Pattern;

/**
 * 개인 코드 형식(ADR-22·0050): 문자열 숫자 4자리, 0으로 시작 가능. 전각 숫자는 받지 않는다. 요청 검사(@Pattern)와 auth 검사가 같은 식을 쓰도록 여기 한 곳에 둔다 —
 * 한쪽만 바뀌면 400이어야 할 입력이 auth에서 500이 된다.
 */
public final class PersonalCodes {

    /** 반드시 있어야 하는 칸(학생 입장) */
    public static final String REGEXP = "^[0-9]{4}$";

    /** 지정은 선택인 칸(학생 등록·재발급): 없음·빈 문자열·4자리 */
    public static final String OPTIONAL_REGEXP = "^([0-9]{4})?$";

    public static final String MESSAGE = "개인 코드는 숫자 4자리예요";

    private static final Pattern FORMAT = Pattern.compile(REGEXP);

    private PersonalCodes() {}

    /** 형식이 틀리면 IllegalArgumentException. 사용자 입력은 요청 검사(400)가 먼저 막으므로 여기 걸리면 호출자 버그다 — 메시지에 값을 넣지 않는다 */
    public static void requireFormat(String code) {
        if (code == null || !FORMAT.matcher(code).matches()) {
            throw new IllegalArgumentException("개인 코드는 숫자 4자리여야 한다");
        }
    }
}
