package com.jglearning.gradingeval.metrics;

/**
 * 비율의 95% Wilson 점수 구간. 오류 0건이어도 상한이 0이 아니라서 "칸이 적어 아직 모름"을 드러낸다(정규 근사는 0건이면 구간 폭 0).
 *
 * <p>같은 사진의 칸은 서로 독립이 아니라 실제 구간은 이보다 넓다(결과 표 고정 문구).
 */
public final class Wilson {

    /** 양쪽 95% */
    public static final double Z = 1.959964;

    private Wilson() {}

    public static double lower(int x, int n) {
        check(x, n);
        return Math.max(0.0, center(x, n) - half(x, n));
    }

    public static double upper(int x, int n) {
        check(x, n);
        return Math.min(1.0, center(x, n) + half(x, n));
    }

    private static double center(int x, int n) {
        double p = (double) x / n;
        double z2 = Z * Z;
        return (p + z2 / (2.0 * n)) / (1 + z2 / n);
    }

    private static double half(int x, int n) {
        double p = (double) x / n;
        double z2 = Z * Z;
        return Z * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n)) / (1 + z2 / n);
    }

    private static void check(int x, int n) {
        if (n <= 0) {
            throw new IllegalArgumentException("분모가 0 이하: " + n);
        }
        if (x < 0 || x > n) {
            throw new IllegalArgumentException("분자가 0.." + n + " 밖: " + x);
        }
    }
}
