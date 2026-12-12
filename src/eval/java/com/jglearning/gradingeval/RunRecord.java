package com.jglearning.gradingeval;

import java.util.List;
import java.util.Map;

/**
 * 실행 기록(run.json). 같은 조건으로 다시 돌릴 수 있게 설정을 모두 남김.
 *
 * @param modelsByPhotoCount 실제 응답 모델별 사진 수(서버 측 fallback으로 사진마다 다를 수 있음)
 * @param promptVersion 응답이 알려 준 프롬프트 버전(여럿이면 쉼표로)
 * @param temperature 요청에 넣지 않아 "unset"
 * @param passes 1 또는 2(repeat). 토큰·비용은 모든 pass 합계
 * @param photosRequested 읽기를 요청한 사진 수(실패 포함, 모든 pass). 장당 비용 분모
 * @param tokenlessPhotos read 안에서 실패해 토큰을 알 수 없는 사진 수(비용 과소)
 * @param failedPhotos 첫 pass에서 읽기에 실패한 사진 → 실패 종류
 * @param secondPass passes가 2일 때 두 번째 pass 기록, 1이면 null
 * @param startedAt ISO-8601 UTC
 */
public record RunRecord(
        String requestedModel,
        Map<String, Integer> modelsByPhotoCount,
        String resize,
        String promptVersion,
        String temperature,
        String effort,
        String setName,
        int setVersion,
        List<String> sections,
        String purpose,
        int passes,
        long inputTokens,
        long outputTokens,
        double priceInPerMTok,
        double priceOutPerMTok,
        double costUsd,
        int photosRequested,
        int tokenlessPhotos,
        Map<String, String> failedPhotos,
        PassRecord secondPass,
        String startedAt) {

    public RunRecord {
        modelsByPhotoCount = Map.copyOf(modelsByPhotoCount);
        sections = List.copyOf(sections);
        failedPhotos = Map.copyOf(failedPhotos);
        if ((passes == 2) != (secondPass != null)) {
            throw new IllegalArgumentException("두 번째 실행 기록은 passes가 2일 때만: passes " + passes);
        }
    }

    /**
     * 두 번째 pass의 응답 모델·프롬프트 버전·실패. 토큰·비용은 두 pass 합계라 모델·실패도 둘 다 남김
     *
     * @param failedPhotos 사진 → 실패 종류
     */
    public record PassRecord(
            Map<String, Integer> modelsByPhotoCount, String promptVersion, Map<String, String> failedPhotos) {
        public PassRecord {
            modelsByPhotoCount = Map.copyOf(modelsByPhotoCount);
            failedPhotos = Map.copyOf(failedPhotos);
        }
    }

    /** 비교 결과에 붙일 모델 표기: 한 모델이면 그 이름, 여럿이면 "이름×사진 수" 목록, 없으면 요청 모델 */
    public String modelLabel() {
        return modelLabel(modelsByPhotoCount, requestedModel);
    }

    static String modelLabel(Map<String, Integer> counts, String requested) {
        if (counts.isEmpty()) {
            return requested;
        }
        if (counts.size() == 1) {
            return counts.keySet().iterator().next();
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "×" + e.getValue())
                .reduce((x, y) -> x + ", " + y)
                .orElseThrow();
    }

    public double costPerPhoto() {
        return photosRequested == 0 ? 0.0 : costUsd / photosRequested;
    }
}
