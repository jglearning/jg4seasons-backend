package com.jglearning.gradingeval;

import java.util.List;

/**
 * 결과 표의 사진별 한 줄.
 *
 * @param tags manifest의 사진 태그 그대로
 * @param cells 칸 수(읽기 실패면 0)
 * @param mismatches 자동 판정했는데 라벨과 다른 칸 수(illegible 제외, 모든 영역)
 * @param model 실제 응답 모델. 토큰을 모르는 실패면 null
 * @param failure 읽기 실패 종류. 성공이면 null
 */
public record PhotoRow(
        String file, String section, List<String> tags, int cells, int mismatches, String model, String failure) {

    public PhotoRow {
        tags = List.copyOf(tags);
    }
}
