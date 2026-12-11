package com.jglearning.jg4seasons.infra.storage;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/** 테스트용 사진 저장소(외부 호출 없음). 테스트가 {@link #put}으로 "올라간 사진"을 만든다. 테스트마다 {@link #clear} */
public class MemoryPhotoStorage implements PhotoStorage {

    private record Photo(byte[] bytes, String contentType) {}

    private final Map<String, Photo> photos = new ConcurrentHashMap<>();
    private volatile Duration lastViewTtl;
    private volatile boolean viewUrls = true;
    private volatile boolean failNextPresignPut;
    private volatile OptionalLong lastPutLength = OptionalLong.empty();
    private final Clock clock;

    public MemoryPhotoStorage(Clock clock) {
        this.clock = clock;
    }

    public void put(String key, byte[] bytes, String contentType) {
        photos.put(key, new Photo(bytes.clone(), contentType));
    }

    /** 내용 없이 크기만 정한 사진(크기 한도 테스트용) */
    public void putSized(String key, int size, String contentType) {
        put(key, new byte[size], contentType);
    }

    /** 마지막 보기 주소 요청의 유효 시간 */
    public Duration lastViewTtl() {
        return lastViewTtl;
    }

    /** false면 보기 주소를 주지 않는다(로컬 폴더 저장소처럼) */
    public void viewUrls(boolean on) {
        this.viewUrls = on;
    }

    /** 다음 업로드 주소 서명 한 번을 실패시킨다(서명 오류 테스트용) */
    public void failNextPresignPut() {
        this.failNextPresignPut = true;
    }

    public void clear() {
        photos.clear();
        lastViewTtl = null;
        viewUrls = true;
        failNextPresignPut = false;
        lastPutLength = OptionalLong.empty();
    }

    /** 마지막 업로드 주소 서명에 넣은 길이. 서명 요청이 없었거나 길이 없이 서명했으면 empty */
    public OptionalLong lastPutLength() {
        return lastPutLength;
    }

    @Override
    public UploadTicket presignPut(String key, String contentType, OptionalLong contentLength, Duration ttl) {
        lastPutLength = contentLength;
        // S3 구현과 같은 전제: 0 이하 길이가 새어 들어오면 wordtest 테스트가 500으로 드러낸다
        if (contentLength.isPresent() && contentLength.getAsLong() <= 0) {
            throw new IllegalArgumentException("업로드 길이는 1 이상");
        }
        if (failNextPresignPut) {
            failNextPresignPut = false;
            throw new IllegalStateException("서명 실패(테스트)");
        }
        return new UploadTicket(
                URI.create("https://photos.test/" + key + "?signed"),
                Map.of("Content-Type", contentType),
                clock.instant().plus(ttl));
    }

    @Override
    public Optional<StoredPhoto> head(String key) {
        Photo photo = photos.get(key);
        return photo == null
                ? Optional.empty()
                : Optional.of(new StoredPhoto(photo.bytes().length, photo.contentType()));
    }

    @Override
    public byte[] read(String key, long maxBytes) {
        Photo photo = photos.get(key);
        if (photo == null) {
            throw new NoSuchElementException("사진이 없다");
        }
        if (photo.bytes().length > maxBytes) {
            throw new PhotoTooLargeException(maxBytes);
        }
        return photo.bytes().clone();
    }

    @Override
    public Optional<URI> presignGet(String key, Duration ttl) {
        lastViewTtl = ttl;
        if (!viewUrls) {
            return Optional.empty();
        }
        return Optional.of(URI.create("https://photos.test/" + key + "?view"));
    }
}
