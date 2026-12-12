package com.jglearning.gradingeval;

/** 실행 목적. smoke = 틀이 도는지 확인(기준선 아님), baseline = 기준선 */
public enum Purpose {
    SMOKE("smoke"),
    BASELINE("baseline");

    private final String value;

    Purpose(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Purpose parse(String value) {
        for (Purpose p : values()) {
            if (p.value.equals(value)) {
                return p;
            }
        }
        throw new IllegalArgumentException("--purpose는 smoke 또는 baseline: " + value);
    }
}
