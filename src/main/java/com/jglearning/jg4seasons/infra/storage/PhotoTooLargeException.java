package com.jglearning.jg4seasons.infra.storage;

/**
 * 읽으려는 사진이 상한보다 크다. 업로드 주소는 정한 길이로만 서명하지만, 읽는 쪽에서도 상한을 넘겨 메모리에 올리지 않게 막는 마지막 확인
 */
public class PhotoTooLargeException extends RuntimeException {

    public PhotoTooLargeException(long maxBytes) {
        super("사진이 " + maxBytes + "바이트보다 크다");
    }
}
