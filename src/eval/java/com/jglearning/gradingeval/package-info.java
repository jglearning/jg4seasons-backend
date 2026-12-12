/**
 * 단어시험 채점 평가셋 실행기(이슈 #144). 고정 사진·확정 라벨로 운영 읽기·판정의 정확도와 비용을 잰다.
 *
 * <p>앱 기본 패키지({@code com.jglearning.jg4seasons}) 밖에 두어 ArchUnit 모듈 규칙 대상이 아니고, 운영 jar에도 들어가지
 * 않는다(bootJar 검사). Spring·DB 없이 실행한다.
 */
package com.jglearning.gradingeval;
