package com.jglearning.jg4seasons.teacher.web;

import com.jglearning.jg4seasons.infra.web.error.ApiException;

/** 교사 매트릭스(4.2 청취·단어시험)의 seq 범위 검사. 1~99는 파라미터의 Bean Validation이, 짝과 순서는 여기서 */
final class SeqRange {

    private SeqRange() {}

    /** fromSeq·toSeq는 둘 다 보내거나 둘 다 뺀다, from ≤ to. 어기면 400 VALIDATION */
    static void validate(Integer fromSeq, Integer toSeq) {
        if (fromSeq != null && toSeq == null) {
            throw ApiException.validation("toSeq", "fromSeq와 함께 보내 주세요");
        }
        if (fromSeq == null && toSeq != null) {
            throw ApiException.validation("fromSeq", "toSeq와 함께 보내 주세요");
        }
        if (fromSeq != null && fromSeq > toSeq) {
            throw ApiException.validation("fromSeq", "fromSeq는 toSeq보다 클 수 없어요");
        }
    }
}
