package com.jglearning.jg4seasons.auth.api;

import java.util.regex.Pattern;

/** 개인 코드 형식(ADR-22·0050): 문자열 숫자 4자리, 0으로 시작 가능. 로그인 요청의 검사식과 같다. 전각 숫자는 받지 않는다. */
public final class PersonalCodes {

    private static final Pattern FORMAT = Pattern.compile("[0-9]{4}");

    private PersonalCodes() {}

    /** 형식이 틀리면 IllegalArgumentException. 사용자 입력은 요청 검사(400)가 먼저 막으므로 여기 걸리면 호출자 버그다 — 메시지에 값을 넣지 않는다 */
    public static void requireFormat(String code) {
        if (code == null || !FORMAT.matcher(code).matches()) {
            throw new IllegalArgumentException("개인 코드는 숫자 4자리여야 한다");
        }
    }
}
