package com.jglearning.jg4seasons;

import java.util.regex.Pattern;

/**
 * 출력(로그)에 평문 개인 코드가 낱말로 나오는지. 앞뒤가 숫자·hex인 경우(requestId·PID·경로의 id·포트)는 우연이라 빼고 본다 — 출력 전체의 부분 문자열 검사는
 * 확률로 실패한다(이슈 #54와 같은 종류). 범위는 부르는 쪽이 그 요청 동안 찍힌 출력으로 좁힌다. 한계: a~f로 끝나는 낱말에 바로 붙은 번호(`Code0423`)는 놓친다 —
 * 지금 로그 형식(`=`·`:`·따옴표로 구분)에는 없는 모양.
 */
public final class PlainCodeOutput {

    private PlainCodeOutput() {}

    public static boolean printsCode(String output, String code) {
        return Pattern.compile("(?<![0-9a-fA-F])" + Pattern.quote(code) + "(?![0-9a-fA-F])")
                .matcher(output)
                .find();
    }
}
