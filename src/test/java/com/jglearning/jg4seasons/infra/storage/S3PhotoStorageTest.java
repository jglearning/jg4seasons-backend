package com.jglearning.jg4seasons.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/** S3 presigned 주소(서명은 서버 안에서 계산 — 네트워크 없음). 자격은 가짜 고정값 */
class S3PhotoStorageTest {

    static final Instant NOW = Instant.parse("2026-11-26T05:05:00Z");
    static final String BUCKET = "test-homework-bucket";
    static final String KEY = "homework/1/42/0b9e1c2d-3f4a-4b5c-8d6e-7f8091a2b3c4.jpg";

    S3Presigner presigner;
    S3Client client;
    S3PhotoStorage storage;

    @BeforeEach
    void setUp() {
        StaticCredentialsProvider credentials =
                StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIATESTTESTTEST", "secret"));
        presigner = S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(credentials)
                .build();
        client = S3Client.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(credentials)
                .build();
        storage = new S3PhotoStorage(client, presigner, BUCKET, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        presigner.close();
        client.close();
    }

    @Test
    void 업로드_주소는_버킷_키_5분_만료와_길이_형식_서명을_담는다() {
        UploadTicket ticket = storage.presignPut(KEY, "image/jpeg", 12345, Duration.ofMinutes(5));

        URI url = ticket.uploadUrl();
        assertThat(url.getScheme()).isEqualTo("https");
        assertThat(url.getHost()).startsWith(BUCKET + ".s3.");
        assertThat(url.getPath()).isEqualTo("/" + KEY);
        // 서명에 길이가 들어가 S3가 다른 크기의 PUT을 거부한다. 헤더는 브라우저가 본문 크기로 채우므로 응답 headers에는 넣지 않는다
        assertThat(url.getQuery())
                .contains("X-Amz-Expires=300")
                .contains("X-Amz-SignedHeaders=content-length;content-type;host");
        assertThat(ticket.headers()).isEqualTo(Map.of("Content-Type", "image/jpeg"));
        assertThat(ticket.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    }

    /** 주소에는 서명한 헤더의 이름만 나온다. 값이 다르면 운영의 모든 PUT이 403이라 서명 요청에서 값을 본다 */
    @Test
    void 서명하는_길이와_형식은_받은_값_그대로다() {
        S3Presigner spied = mock(S3Presigner.class, delegatesTo(presigner));
        S3PhotoStorage spiedStorage = new S3PhotoStorage(client, spied, BUCKET, Clock.fixed(NOW, ZoneOffset.UTC));

        spiedStorage.presignPut(KEY, "image/png", 12345, Duration.ofMinutes(5));

        ArgumentCaptor<PutObjectPresignRequest> signed = ArgumentCaptor.forClass(PutObjectPresignRequest.class);
        verify(spied).presignPutObject(signed.capture());
        assertThat(signed.getValue().putObjectRequest().contentLength()).isEqualTo(12345L);
        assertThat(signed.getValue().putObjectRequest().contentType()).isEqualTo("image/png");
    }

    @Test
    void 길이가_0_이하면_서명하지_않는다() {
        // content-length: 0으로 서명하면 빈 PUT이 정상 업로드로 통과한다
        for (long length : new long[] {0, -1}) {
            assertThatThrownBy(() -> storage.presignPut(KEY, "image/jpeg", length, Duration.ofMinutes(5)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void 보기_주소는_GET_서명() {
        URI url = storage.presignGet(KEY, Duration.ofMinutes(10)).orElseThrow();

        assertThat(url.getPath()).isEqualTo("/" + KEY);
        assertThat(url.getQuery()).contains("X-Amz-Expires=600").contains("X-Amz-SignedHeaders=host");
    }
}
