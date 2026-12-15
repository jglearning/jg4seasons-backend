package com.jglearning.jg4seasons.auth;

/**
 * 암호화한 개인 코드를 풀 수 없음(ADR 0054). 조회는 그 학생만 null로 내고, verify·fill은 불일치로 센다 — 반 전체를 멈추지 않는다. 메시지에 평문·키·암호문을
 * 넣지 않는다.
 */
class PersonalCodeUnreadableException extends RuntimeException {

    enum Reason {
        /** 설정에 그 행의 키 버전이 없음(옛 키를 너무 일찍 지움 등) */
        UNKNOWN_KEY_VERSION,
        /** 태그 검증 실패: 다른 학생 행에서 옮겨 붙임, 바이트 손상, 같은 버전의 다른 키, 길이가 틀림 */
        TAMPERED
    }

    private final Reason reason;

    PersonalCodeUnreadableException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }
}
