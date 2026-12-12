package com.jglearning.gradingeval.metrics;

/**
 * 지표 한 줄. 이름·목표값은 이 클래스 상수 한 곳(기획서 v2 §지표, 이슈 #144 지표 정의).
 *
 * <p>통과: 오류율 지표는 Wilson 상한 ≤ 목표, 비율 지표는 Wilson 하한 ≥ 목표. 목표가 없는 지표는 {@link Status#INFO}(표시만).
 *
 * @param rate 점추정(분모 0이면 NaN)
 * @param lower 95% Wilson 하한(분모 0이면 NaN)
 * @param upper 95% Wilson 상한(분모 0이면 NaN)
 * @param target 목표값. 없으면 null
 * @param note 잴 수 없는 이유 등. 없으면 빈 문자열
 */
public record Metric(
        String name,
        int numerator,
        int denominator,
        double rate,
        double lower,
        double upper,
        Double target,
        Direction direction,
        Status status,
        String note) {

    public Metric {
        // 판정 방향이 있는데 목표가 없으면 분모가 생기는 순간 언박싱 NPE. 반대는 목표가 결과 표에만 보이고 판정에 안 쓰임
        if ((direction == Direction.NONE) != (target == null)) {
            throw new IllegalArgumentException(name + ": 목표는 판정 방향이 있을 때만(방향 " + direction + ", 목표 " + target + ")");
        }
        if ((denominator == 0) != (status == Status.NOT_MEASURABLE)) {
            throw new IllegalArgumentException(name + ": 분모 0과 잴 수 없음은 함께(분모 " + denominator + ", 상태 " + status + ")");
        }
    }

    public static final String ACCURACY_ERROR = "자동 판정 정확도(오류율)";
    public static final String CORRECT_AS_WRONG = "맞는 답을 틀림 처리";
    public static final String WRONG_AS_CORRECT = "틀린 답을 맞음 처리";
    public static final String AUTO_START = "자동 처리 비율(시작)";
    public static final String AUTO_GOAL = "자동 처리 비율(목표)";
    public static final String BLANK_MATCH = "빈칸 판정 일치(참고)";
    public static final String CORRECTED = "정답 쪽으로 고쳐 읽음";
    public static final String JUDGE_ERRORS = "판정 오류(오판정 중)";

    public static final double ACCURACY_ERROR_TARGET = 0.02;
    public static final double CORRECT_AS_WRONG_TARGET = 0.005;
    public static final double WRONG_AS_CORRECT_TARGET = 0.02;
    public static final double AUTO_START_TARGET = 0.50;
    public static final double AUTO_GOAL_TARGET = 0.85;

    /** ERROR_MAX = 낮을수록 좋음(상한으로 판정), RATE_MIN = 높을수록 좋음(하한으로 판정), NONE = 표시만 */
    public enum Direction {
        ERROR_MAX,
        RATE_MIN,
        NONE
    }

    public enum Status {
        PASS,
        FAIL,
        NOT_MEASURABLE,
        INFO
    }

    /** 분모가 0이면 NOT_MEASURABLE(이유는 emptyNote) */
    public static Metric of(String name, int x, int n, Double target, Direction direction, String emptyNote) {
        if (n == 0) {
            return new Metric(
                    name,
                    0,
                    0,
                    Double.NaN,
                    Double.NaN,
                    Double.NaN,
                    target,
                    direction,
                    Status.NOT_MEASURABLE,
                    emptyNote);
        }
        double lower = Wilson.lower(x, n);
        double upper = Wilson.upper(x, n);
        Status status = switch (direction) {
            case ERROR_MAX -> upper <= target ? Status.PASS : Status.FAIL;
            case RATE_MIN -> lower >= target ? Status.PASS : Status.FAIL;
            case NONE -> Status.INFO;
        };
        return new Metric(name, x, n, (double) x / n, lower, upper, target, direction, status, "");
    }
}
