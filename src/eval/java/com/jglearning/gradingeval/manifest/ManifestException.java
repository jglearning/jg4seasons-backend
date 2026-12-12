package com.jglearning.gradingeval.manifest;

/** 평가셋 manifest 검사 실패. 메시지에 위치(사진 순번·파일·문항 번호)가 들어 있다 */
public class ManifestException extends RuntimeException {

    public ManifestException(String message) {
        super(message);
    }

    public ManifestException(String message, Throwable cause) {
        super(message, cause);
    }
}
