package com.jglearning.jg4seasons.auth;

import java.util.Arrays;

/**
 * 암호화한 개인 코드(ADR 0054): {@code code_cipher}(nonce 12바이트 + 암호문 + 태그 16바이트)와 {@code code_key_version}. 둘은 늘 함께 다닌다 — 한쪽만
 * 있는 행은 V23 CHECK가 막는다. 바이트는 복사해서 받고 돌려준다(밖에서 바꿔도 이 값은 그대로).
 */
final class SealedCode {

    private final byte[] bytes;
    private final int keyVersion;

    SealedCode(byte[] bytes, int keyVersion) {
        if (bytes == null) {
            throw new IllegalArgumentException("암호문이 없다");
        }
        this.bytes = bytes.clone();
        this.keyVersion = keyVersion;
    }

    byte[] bytes() {
        return bytes.clone();
    }

    int keyVersion() {
        return keyVersion;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SealedCode that && keyVersion == that.keyVersion && Arrays.equals(bytes, that.bytes);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(bytes) + keyVersion;
    }

    @Override
    public String toString() {
        return "SealedCode[keyVersion=" + keyVersion + ", length=" + bytes.length + "]";
    }
}
