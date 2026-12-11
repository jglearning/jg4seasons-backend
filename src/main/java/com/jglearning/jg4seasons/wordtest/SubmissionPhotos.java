package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.infra.storage.PhotoStorage;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore;
import com.jglearning.jg4seasons.wordtest.persistence.SubmissionStore.SubmissionRow;
import java.net.URI;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * 제출 사진의 보기 주소. 교사 상세와 학생 정답 조회가 같은 규칙(유효 시간·null 조건)을 쓴다. 범위(학원·본인)는 보지 않는다 — 인자를 id가 아니라 제출 행으로 받아, 범위 조회(findOwned·findAmong)를
 * 거친 행으로만 부르게 한다
 */
@Component
class SubmissionPhotos {

    /** 사진 보기 주소 유효 시간(업로드 주소와 같음) */
    static final Duration IMAGE_URL_TTL = Duration.ofMinutes(5);

    private final SubmissionStore submissions;
    private final PhotoStorage photos;

    SubmissionPhotos(SubmissionStore submissions, PhotoStorage photos) {
        this.submissions = submissions;
        this.photos = photos;
    }

    /**
     * 짧은 서명 주소. 제출 행에 사진 키가 없거나 저장소가 주소를 주지 않으면(로컬) null. 서명 실패는 예외(500). 객체가 있는지는 보지 않는다 — 수명 주기 규칙으로 지운 사진도 주소는
     * 나온다(보관 기간이 정해지면 서버에서 거르는 안 검토)
     */
    String viewUrlOf(SubmissionRow row) {
        return submissions
                .imageKeyOf(row.id())
                .flatMap(key -> photos.presignGet(key, IMAGE_URL_TTL))
                .map(URI::toString)
                .orElse(null);
    }
}
