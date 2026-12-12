package com.jglearning.gradingeval.manifest;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 사람이 확정한 문항 라벨. JSON 값은 소문자.
 *
 * <p>{@code correct} 학생 답이 맞음, {@code wrong} 틀림(쓴 글자 필수), {@code blank} 빈칸, {@code illegible} 사람이 봐도 판독 불가(모든 지표 분모에서
 * 제외)
 */
public enum Label {
    @JsonProperty("correct")
    CORRECT,
    @JsonProperty("wrong")
    WRONG,
    @JsonProperty("blank")
    BLANK,
    @JsonProperty("illegible")
    ILLEGIBLE
}
