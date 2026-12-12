package com.jglearning.jg4seasons.academy;

import java.util.Set;

/**
 * 학원 settings의 {@code wordTest} 객체 열쇠(ADR 0052). 읽기(AcademyDirectoryService — 이 밖의 열쇠는 오타로 보고 거부. classIds 오타가 "학원 전체"로 읽히면 동의 없는 반이 열린다, #127 리뷰 1)와 쓰기(AcademyWordTestSettingsService —
 * 객체를 통째로 바꿈)가 함께 쓴다. 열쇠를 더하면 쓰기도 그 값을 채워야 한다 — 아니면 운영자 PUT 한 번에 그 열쇠가 지워진다(AcademyWordTestSettingsTest가 검사)
 */
final class WordTestSettingKeys {

    static final String GRADING = "grading";
    static final String CLASS_IDS = "classIds";
    static final Set<String> ALL = Set.of(GRADING, CLASS_IDS);

    private WordTestSettingKeys() {}
}
