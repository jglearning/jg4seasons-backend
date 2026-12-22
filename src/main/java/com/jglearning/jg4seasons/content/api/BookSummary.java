package com.jglearning.jg4seasons.content.api;

/** 책·레벨 표시 정보. season은 "겨울"·"봄"·"여름"·"가을"(블랙은 "새봄"), label은 "Book {시즌 번호}"(L2-B1 → "Book 1"). */
public record BookSummary(
        String bookCode, String season, String label, String levelCode, String levelNameKo, String levelColorHex) {

    /**
     * 묶음 이름: 시즌 이름 + 묶음 번호("겨울 3", 블랙은 "새봄 1"). 학생 회차 목록·홈과 교사 진도표·매트릭스가 같은 이름을 쓰도록 여기 한 곳에서 만든다. module은
     * LessonSummary.module(1부터)
     */
    public String moduleLabel(int module) {
        if (module < 1) {
            throw new IllegalArgumentException("묶음 번호는 1부터다: " + module);
        }
        return season + " " + module;
    }
}
