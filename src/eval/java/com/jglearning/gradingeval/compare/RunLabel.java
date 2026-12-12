package com.jglearning.gradingeval.compare;

/** 비교 결과에 붙이는 실행 이름표: 모델과 읽기 프롬프트 버전 */
public record RunLabel(String model, String promptVersion) {}
