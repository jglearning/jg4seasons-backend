package com.jglearning.gradingeval;

/** 사진 축소: 긴 변 1600px(0단계 프론트 축소와 같은 크기) 또는 원본 그대로 */
public enum Resize {
    R1600("1600"),
    NONE("none");

    private final String value;

    Resize(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Resize parse(String value) {
        for (Resize r : values()) {
            if (r.value.equals(value)) {
                return r;
            }
        }
        throw new IllegalArgumentException("--resize는 1600 또는 none: " + value);
    }
}
