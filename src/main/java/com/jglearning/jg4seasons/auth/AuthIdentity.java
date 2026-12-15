package com.jglearning.jg4seasons.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.regex.Pattern;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 사용자의 인증 수단(ADR-05). 개인 코드는 identifier = HMAC 값(PersonalCodeHasher), 평문 없음.
 *
 * <p>academy_id 칸이 없지만 HMAC에 학원 id가 들어가 값 자체가 학원별이다. 찾은 user_id는 반드시 학원 범위(UserRepository)로 다시 읽는다.
 * 실패 횟수·잠금 칸(failed_attempts·locked_until)은 교사·관리자 비밀번호용 — 학생 개인 코드 잠금은 인메모리(ADR-22).
 */
@Entity
@Table(name = "auth_identity")
@DynamicUpdate // 바뀐 칸만 UPDATE: 로그인(last_used_at)이 읽은 뒤 백필이 채운 암호문을 옛 값으로 되돌리지 않게(ADR 0054)
public class AuthIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Convert(converter = AuthProvider.DbConverter.class)
    @Column(nullable = false, columnDefinition = "enum('personal_code','password','kakao')")
    private AuthProvider provider;

    private String identifier;

    /** password: BCrypt 문자열. personal_code·kakao: null */
    @Column(name = "secret_hash")
    private String secretHash;

    /** 비밀번호 연속 실패 수(교사·관리자). 학생 개인 코드 잠금은 인메모리(LoginAttemptLimiter) */
    @Column(name = "failed_attempts", nullable = false, columnDefinition = "tinyint")
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    /** personal_code: AES-GCM 암호문(ADR 0054, SealedCode). 그 밖·백필 전 행은 null. code_key_version과 늘 함께(V23 CHECK) */
    @Column(name = "code_cipher", columnDefinition = "varbinary(64)")
    private byte[] codeCipher;

    @Column(name = "code_key_version", columnDefinition = "tinyint unsigned")
    private Integer codeKeyVersion;

    private static final Pattern HMAC_HEX = Pattern.compile("^[0-9a-f]{64}$");
    /** nonce 12 + 태그 16바이트(4자리 평문이면 32) ~ code_cipher VARBINARY(64) */
    static final int MIN_CIPHER_BYTES = 28;

    static final int MAX_CIPHER_BYTES = 64;
    private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");

    private static final Pattern NORMALIZED_LOGIN_ID = Pattern.compile("^[a-z0-9._-]{3,30}$");

    static final int MAX_WRONG_PASSWORDS = 5;
    static final Duration PASSWORD_LOCK = Duration.ofMinutes(10);

    protected AuthIdentity() {}

    /**
     * 개인 코드 수단 새 행: 해시와 암호문을 함께 받는다(ADR 0054) — 해시만 있는 행은 앱 경로에서 만들지 않는다. 부르는 곳은 PersonalCodeStore 하나.
     *
     * @param hashedCode PersonalCodeHasher가 만든 소문자 hex 64자. 평문 개인 코드를 넘기면 IllegalArgumentException(값은 메시지에 넣지 않음)
     * @param sealed 같은 코드를 이 학생(userId)으로 암호화한 값
     */
    static AuthIdentity personalCode(long userId, String hashedCode, SealedCode sealed, Instant issuedAt) {
        requireHmac(hashedCode);
        AuthIdentity identity = new AuthIdentity();
        identity.userId = userId;
        identity.provider = AuthProvider.PERSONAL_CODE;
        identity.identifier = hashedCode;
        identity.seal(sealed);
        identity.issuedAt = issuedAt;
        return identity;
    }

    /**
     * 교사·관리자 비밀번호 수단. identifier = 로그인 아이디(전체 학원에서 고유, 이미 정리된 값).
     *
     * @param bcryptHash PasswordEncoder가 만든 BCrypt 문자열. 평문을 넘기면 IllegalArgumentException(값은 메시지에 넣지 않음)
     */
    public static AuthIdentity password(long userId, String loginId, String bcryptHash, Instant issuedAt) {
        if (loginId == null || !NORMALIZED_LOGIN_ID.matcher(loginId).matches()) {
            // 로그인은 정리된 소문자로 조회한다 — 정리 안 된 값이 저장되면 그 계정은 영영 로그인되지 않는다
            throw new IllegalArgumentException("로그인 아이디는 LoginIds.normalize를 거친 3~30자 소문자여야 한다");
        }
        requireBcrypt(bcryptHash);
        AuthIdentity identity = new AuthIdentity();
        identity.userId = userId;
        identity.provider = AuthProvider.PASSWORD;
        identity.identifier = loginId;
        identity.secretHash = bcryptHash;
        identity.issuedAt = issuedAt;
        return identity;
    }

    /**
     * 개인 코드 재발급: 해시와 암호문을 함께 새 값으로 바꾼다 — 옛 코드는 이 순간부터 찾을 수 없다. 개인 코드 수단이 아니면 IllegalStateException. 부르는 곳은
     * PersonalCodeStore 하나(ADR 0054)
     *
     * @param hashedCode PersonalCodeHasher가 만든 소문자 hex 64자(아니면 IllegalArgumentException)
     */
    void reissuePersonalCode(String hashedCode, SealedCode sealed, Instant issuedAt) {
        if (provider != AuthProvider.PERSONAL_CODE) {
            throw new IllegalStateException("개인 코드 수단이 아니다: " + provider);
        }
        requireHmac(hashedCode);
        requireSealed(sealed); // 칸을 바꾸기 전에 — 해시만 바뀐 채로 남지 않게
        this.identifier = hashedCode;
        seal(sealed);
        this.issuedAt = issuedAt;
    }

    /** 저장된 암호문. 백필 전 행·개인 코드가 아닌 수단은 비어 있다 */
    Optional<SealedCode> sealedCode() {
        return codeCipher == null ? Optional.empty() : Optional.of(new SealedCode(codeCipher, codeKeyVersion));
    }

    /**
     * 쓰는 순간에만 칸 범위를 본다: nonce + 태그보다 짧거나 VARBINARY(64)를 넘는 암호문, 1~255 밖 키 버전. 읽을 때({@link #sealedCode()})는 보지 않는다 —
     * 깨진 저장값은 판정이 그 학생만 TAMPERED로 처리한다(반 전체 500 방지).
     */
    private static void requireSealed(SealedCode sealed) {
        if (sealed == null) {
            throw new IllegalArgumentException("개인 코드 암호문이 없다");
        }
        int length = sealed.bytes().length;
        if (length < MIN_CIPHER_BYTES || length > MAX_CIPHER_BYTES) {
            throw new IllegalArgumentException("개인 코드 암호문 길이가 칸 범위 밖이다: " + length);
        }
        int version = sealed.keyVersion();
        if (version < PersonalCodeKeyProperties.MIN_VERSION || version > PersonalCodeKeyProperties.MAX_VERSION) {
            throw new IllegalArgumentException("개인 코드 키 버전이 범위 밖이다: " + version);
        }
    }

    private void seal(SealedCode sealed) {
        requireSealed(sealed);
        this.codeCipher = sealed.bytes();
        this.codeKeyVersion = sealed.keyVersion();
    }

    public void markUsed(Instant at) {
        this.lastUsedAt = at;
    }

    public boolean lockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    /** 지금까지 연속으로 틀린 횟수(로그용) */
    public int failedAttempts() {
        return failedAttempts;
    }

    public Instant lockedUntil() {
        return lockedUntil;
    }

    /**
     * 비밀번호 틀림 1회. 5회째면 잠그고 해제 시각을 돌려준다. 잠금이 끝난 뒤 첫 실패는 1부터 센다. 해제 시각은 초를 올려 저장한다 — DB DATETIME이
     * 소수 초를 반올림해 잠금이 앞당겨지지 않게. 호출자는 이 행을 잠그고(findPasswordIdentityForUpdate) 부른다 — 동시 실패로 5회를 넘지 못하게
     */
    public Optional<Instant> recordWrongPassword(Instant now) {
        if (lockedAt(now)) {
            return Optional.of(lockedUntil); // 잠긴 동안은 세지도 늘리지도 않는다(호출 순서에 기대지 않게)
        }
        if (lockedUntil != null) {
            failedAttempts = 0;
            lockedUntil = null;
        }
        failedAttempts++;
        if (failedAttempts >= MAX_WRONG_PASSWORDS) {
            lockedUntil = ceilToSecond(now).plus(PASSWORD_LOCK);
            return Optional.of(lockedUntil);
        }
        return Optional.empty();
    }

    /** 비밀번호 맞음: 실패 0, 잠금 해제. 계정 단위라 남의 계정 횟수를 지울 수 없다 */
    public void recordSuccess(Instant now) {
        failedAttempts = 0;
        lockedUntil = null;
        lastUsedAt = now;
    }

    /** 관리자가 비밀번호를 재설정: 실패 0, 잠금 해제 */
    public void changePassword(String bcryptHash, Instant now) {
        requireBcrypt(bcryptHash);
        secretHash = bcryptHash;
        failedAttempts = 0;
        lockedUntil = null;
        issuedAt = now;
    }

    /** 비밀번호 비교용 BCrypt 문자열 */
    public String secretHash() {
        return secretHash;
    }

    /** 저장값(개인 코드면 HMAC, 비밀번호면 로그인 아이디). 같은 묶음 재발급에서 옛 코드를 피하는 데 쓴다 */
    String identifier() {
        return identifier;
    }

    public String loginId() {
        return provider == AuthProvider.PASSWORD ? identifier : null;
    }

    private static void requireHmac(String hashedCode) {
        if (hashedCode == null || !HMAC_HEX.matcher(hashedCode).matches()) {
            throw new IllegalArgumentException("개인 코드 저장값은 HMAC(소문자 hex 64자)이어야 한다");
        }
    }

    private static void requireBcrypt(String hash) {
        if (hash == null || !BCRYPT.matcher(hash).matches()) {
            throw new IllegalArgumentException("비밀번호 저장값은 BCrypt 해시여야 한다");
        }
    }

    private static Instant ceilToSecond(Instant instant) {
        Instant floor = instant.truncatedTo(ChronoUnit.SECONDS);
        return floor.equals(instant) ? floor : floor.plusSeconds(1);
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public AuthProvider getProvider() {
        return provider;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }
}
