package com.jglearning.gradingeval;

/**
 * 실행 설정.
 *
 * @param priceInPerMTok 입력 단가(USD / 100만 토큰). 코드에 박지 않고 실행마다 받음
 * @param priceOutPerMTok 출력 단가(USD / 100만 토큰)
 * @param repeat 1~{@value #MAX_REPEAT}(같은 설정으로 여러 번 돌려 흔들림 측정. 대표 지표는 1회차)
 * @param requestedModel 요청한 모델 이름(실제 응답 모델은 사진마다 기록)
 */
public record RunOptions(
        Purpose purpose,
        double priceInPerMTok,
        double priceOutPerMTok,
        int repeat,
        Resize resize,
        String requestedModel) {

    public static final int MAX_REPEAT = 5;

    /** 범위 밖·숫자 아닌 --repeat 값의 오류 문구 */
    public static String repeatMessage(String value) {
        return "--repeat는 1~" + MAX_REPEAT + ": " + value;
    }

    public RunOptions {
        if (repeat < 1 || repeat > MAX_REPEAT) {
            throw new IllegalArgumentException(repeatMessage(String.valueOf(repeat)));
        }
        // 0은 자리 표시로 넣은 값일 수 있어 비용이 공짜처럼 보임. NaN은 음수 검사를 지나 비용이 NaN이 됨
        if (!(Double.isFinite(priceInPerMTok) && priceInPerMTok > 0)
                || !(Double.isFinite(priceOutPerMTok) && priceOutPerMTok > 0)) {
            throw new IllegalArgumentException(
                    "단가는 0보다 큰 수(USD / 100만 토큰): 입력 " + priceInPerMTok + ", 출력 " + priceOutPerMTok);
        }
    }
}
