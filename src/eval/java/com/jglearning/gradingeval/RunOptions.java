package com.jglearning.gradingeval;

/**
 * 실행 설정.
 *
 * @param priceInPerMTok 입력 단가(USD / 100만 토큰). 코드에 박지 않고 실행마다 받음
 * @param priceOutPerMTok 출력 단가(USD / 100만 토큰)
 * @param repeat 1 또는 2(같은 설정으로 두 번 돌려 흔들림 측정)
 * @param requestedModel 요청한 모델 이름(실제 응답 모델은 사진마다 기록)
 */
public record RunOptions(
        Purpose purpose,
        double priceInPerMTok,
        double priceOutPerMTok,
        int repeat,
        Resize resize,
        String requestedModel) {

    public RunOptions {
        if (repeat != 1 && repeat != 2) {
            throw new IllegalArgumentException("--repeat는 1 또는 2: " + repeat);
        }
        if (priceInPerMTok < 0 || priceOutPerMTok < 0) {
            throw new IllegalArgumentException("단가가 음수");
        }
    }
}
