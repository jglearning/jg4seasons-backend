package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.AcademyRegistry;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 코드 암호문 일회성 작업(ADR 0054): fill·verify·rewrap. 백필은 DB의 모든 학원을 돌므로 단언은 이 테스트가 만든 학생 행으로 하고, 전체 건수는 "다시 돌리면
 * 0건"에만 쓴다. 해시만 있는 행(V23 이전 행)은 앱이 만들지 않아 JDBC로 넣는다. 테스트 키 설정: 버전 1·2, 활성 2 — 버전 1은 옛 키 역할.
 */
@IntegrationTest
@Transactional
class PersonalCodeBackfillTest {

    static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");

    @Autowired
    PersonalCodeBackfill backfill;

    @Autowired
    PersonalCodeStore codeStore;

    @Autowired
    PersonalCodeHasher hasher;

    @Autowired
    PersonalCodeCipher cipher;

    @Autowired
    PersonalCodeKeyProperties keyProperties;

    @Autowired
    AuthProperties authProperties;

    @Autowired
    AuthIdentityRepository identities;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManager em;

    @Autowired
    AcademyRegistry academies;

    @Autowired
    UserRepository users;

    @Autowired
    PersonalCodeReader reader;

    @Autowired
    PlatformTransactionManager transactionManager;

    TestData data;
    long academyId;

    @BeforeEach
    void setUp() {
        data = new TestData(jdbc);
        academyId = data.academy("백필 학원");
    }

    // fill

    @Test
    void fill은_암호문_없는_행을_채우고_다시_돌리면_바뀌는_행이_없다() {
        long a = hashOnly("가나", "1111");
        long b = hashOnly("다라", "2222");
        long c = hashOnly("마바", "0420");

        PersonalCodeBackfill.FillResult first = backfill.fill();

        assertThat(first.filled()).isGreaterThanOrEqualTo(3);
        assertThat(codeOf(a)).isEqualTo("1111");
        assertThat(codeOf(b)).isEqualTo("2222");
        assertThat(codeOf(c)).isEqualTo("0420");
        assertThat(keyVersionOf(a)).isEqualTo(cipher.activeVersion());

        PersonalCodeBackfill.FillResult again = backfill.fill();
        assertThat(again.filled()).isZero();
        assertThat(again.changedMeanwhile()).isZero();
    }

    @Test
    void fill은_해시만_바뀐_행을_새_해시의_코드로_다시_채운다() {
        // 옛 버전 앱·DB 직접 수정으로 해시만 바뀐 행: 카드에 옛 번호가 찍히면 안 된다
        long a = written("가나", "1111");
        jdbc.update(
                "update auth_identity set identifier = ? where user_id = ? and provider = 'personal_code'",
                hasher.hash(academyId, "2222"),
                a);

        backfill.fill();

        assertThat(codeOf(a)).isEqualTo("2222");
    }

    @Test
    void fill은_풀리지_않는_암호문도_다시_채운다() {
        long a = written("가나", "1111");
        long b = written("다라", "2222");
        jdbc.update(
                "update auth_identity set code_cipher = ? where user_id = ? and provider = 'personal_code'",
                new byte[32],
                a);
        jdbc.update(
                "update auth_identity set code_key_version = 9 where user_id = ? and provider = 'personal_code'", b);

        PersonalCodeBackfill.FillResult result = backfill.fill();

        assertThat(codeOf(a)).isEqualTo("1111");
        assertThat(codeOf(b)).isEqualTo("2222");
        // 첫 fill에서는 MISSING만 나와야 정상: 이유별 건수로 키 설정 문제를 드러낸다(리뷰 3)
        assertThat(result.unreadable().get(PersonalCodeReader.Problem.TAMPERED)).isGreaterThanOrEqualTo(1);
        assertThat(result.unreadable().get(PersonalCodeReader.Problem.UNKNOWN_KEY_VERSION))
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void fill은_되찾지_못한_행을_그대로_두고_학생_id를_돌려준다() {
        // 형식 밖 값(전각 숫자)으로 DB를 직접 고친 행: 0000~9999 표에 없다
        long odd = hashOnly("가나", "１２３４");
        long fine = hashOnly("다라", "1111");

        PersonalCodeBackfill.FillResult result = backfill.fill();

        assertThat(result.unresolvedUserIds()).contains(odd).doesNotContain(fine);
        assertThat(row(odd).get("code_cipher")).isNull();
        assertThat(codeOf(fine)).isEqualTo("1111");
        assertThat(new PersonalCodeBackfillRunner(backfill, PersonalCodeBackfillRunner.Mode.FILL, code -> {}).runMode())
                .isEqualTo(1);
    }

    @Test
    void fill은_읽은_뒤_재발급된_행을_옛_코드로_덮지_않는다() {
        long a = hashOnly("가나", "1111");
        long identityId = ((Number) row(a).get("id")).longValue();
        String staleIdentifier = hasher.hash(academyId, "1111");
        codeStore.write(academyId, a, "2222", NOW); // 백필이 읽은 뒤 앱이 재발급
        em.flush();

        SealedCode stale = cipher.seal(a, "1111");
        int updated = identities.fillCodeCipher(identityId, staleIdentifier, stale.bytes(), stale.keyVersion());

        assertThat(updated).isZero();
        assertThat(codeOf(a)).isEqualTo("2222");
    }

    @Test
    void fill_본체는_읽은_뒤_재발급된_행을_건너뛰고_changedMeanwhile로_센다() {
        long a = hashOnly("가나", "1111");
        long identityId = ((Number) row(a).get("id")).longValue();
        // 백필이 행을 읽은 뒤, 그 행의 UPDATE 직전에 앱이 재발급한다
        PersonalCodeBackfill racing = backfillWith(
                interceptBefore("fillCodeCipher", identityId, () -> codeStore.write(academyId, a, "2222", NOW)));

        PersonalCodeBackfill.FillResult result = racing.fill();

        assertThat(result.changedMeanwhile()).isGreaterThanOrEqualTo(1);
        assertThat(codeOf(a)).isEqualTo("2222");
    }

    @Test
    void fill은_퇴원생_행도_채운다() {
        long a = hashOnly("가나", "1111");
        jdbc.update("update `user` set status = 'inactive' where id = ?", a);

        backfill.fill();

        assertThat(codeOf(a)).isEqualTo("1111");
    }

    // verify

    @Test
    void verify는_예외_없이_암호문_없음과_어긋남을_센다() {
        long healthy = written("가나", "1111");
        long missing = hashOnly("다라", "2222");
        long hashChanged = written("마바", "3333");
        long tampered = written("사아", "4444");
        long unknownVersion = written("자차", "5555");
        jdbc.update(
                "update auth_identity set identifier = ? where user_id = ? and provider = 'personal_code'",
                hasher.hash(academyId, "9999"),
                hashChanged);
        jdbc.update(
                "update auth_identity set code_cipher = ? where user_id = ? and provider = 'personal_code'",
                new byte[32],
                tampered);
        jdbc.update(
                "update auth_identity set code_key_version = 9 where user_id = ? and provider = 'personal_code'",
                unknownVersion);

        PersonalCodeBackfill.VerifyResult result = backfill.verify();

        assertThat(result.ok()).isFalse();
        assertThat(result.missingUserIds()).contains(missing).doesNotContain(healthy);
        assertThat(result.mismatchedUserIds())
                .contains(hashChanged, tampered, unknownVersion)
                .doesNotContain(healthy, missing);
        assertThat(new PersonalCodeBackfillRunner(backfill, PersonalCodeBackfillRunner.Mode.VERIFY, code -> {})
                        .runMode())
                .isEqualTo(1);
    }

    @Test
    void fill_뒤_verify는_이_학원에서_어긋남이_없다() {
        long a = hashOnly("가나", "1111");
        long b = written("다라", "2222");

        backfill.fill();
        PersonalCodeBackfill.VerifyResult result = backfill.verify();

        assertThat(result.missingUserIds()).doesNotContain(a, b);
        assertThat(result.mismatchedUserIds()).doesNotContain(a, b);
    }

    // rewrap

    @Test
    void rewrap은_옛_버전_행을_활성_버전으로_바꾸고_다시_돌리면_0건() {
        long a = oldVersion("가나", "1111");
        long b = oldVersion("다라", "0420");
        assertThat(keyVersionOf(a)).isEqualTo(1);
        assertThat(backfill.verify().notActiveVersion()).isGreaterThanOrEqualTo(2);

        PersonalCodeBackfill.RewrapResult first = backfill.rewrap();

        assertThat(first.rewrapped()).isGreaterThanOrEqualTo(2);
        assertThat(keyVersionOf(a)).isEqualTo(2);
        assertThat(keyVersionOf(b)).isEqualTo(2);
        assertThat(codeOf(a)).isEqualTo("1111");
        assertThat(codeOf(b)).isEqualTo("0420");

        PersonalCodeBackfill.RewrapResult again = backfill.rewrap();
        assertThat(again.rewrapped()).isZero();
        assertThat(again.changedMeanwhile()).isZero();
    }

    @Test
    void rewrap은_풀리지_않거나_어긋난_옛_버전_행을_건너뛴다() {
        long mismatched = oldVersion("가나", "1111");
        jdbc.update(
                "update auth_identity set identifier = ? where user_id = ? and provider = 'personal_code'",
                hasher.hash(academyId, "2222"),
                mismatched);

        long tampered = oldVersion("다라", "3333");
        jdbc.update(
                "update auth_identity set code_cipher = ? where user_id = ? and provider = 'personal_code'",
                new byte[32],
                tampered);

        PersonalCodeBackfill.RewrapResult result = backfill.rewrap();

        assertThat(result.skippedUserIds()).contains(mismatched, tampered);
        assertThat(keyVersionOf(mismatched)).isEqualTo(1);
        assertThat(keyVersionOf(tampered)).isEqualTo(1);
    }

    @Test
    void rewrap_본체는_읽은_뒤_재발급된_행을_건너뛰고_changedMeanwhile로_센다() {
        long a = oldVersion("가나", "1111");
        long identityId = ((Number) row(a).get("id")).longValue();
        PersonalCodeBackfill racing = backfillWith(
                interceptBefore("rewrapCodeCipher", identityId, () -> codeStore.write(academyId, a, "2222", NOW)));

        PersonalCodeBackfill.RewrapResult result = racing.rewrap();

        assertThat(result.changedMeanwhile()).isGreaterThanOrEqualTo(1);
        assertThat(codeOf(a)).isEqualTo("2222");
    }

    @Test
    void rewrap은_해시가_같아도_암호문이_바뀐_행을_덮지_않는다() {
        long a = oldVersion("가나", "1111");
        Map<String, Object> before = row(a);

        SealedCode next = cipher.seal(a, "1111");
        int updated = identities.rewrapCodeCipher(
                ((Number) before.get("id")).longValue(),
                (String) before.get("identifier"),
                new byte[32], // 읽은 뒤 다른 암호문으로 바뀐 경우
                next.bytes(),
                next.keyVersion());

        assertThat(updated).isZero();
        assertThat(keyVersionOf(a)).isEqualTo(1);
    }

    @Test
    void rewrap은_읽은_뒤_바뀐_암호문을_덮지_않는다() {
        long a = oldVersion("가나", "1111");
        Map<String, Object> before = row(a);
        byte[] oldCipher = (byte[]) before.get("code_cipher");
        codeStore.write(academyId, a, "2222", NOW); // 읽은 뒤 재발급
        em.flush();

        SealedCode next = cipher.seal(a, "1111");
        int updated = identities.rewrapCodeCipher(
                ((Number) before.get("id")).longValue(),
                (String) before.get("identifier"),
                oldCipher,
                next.bytes(),
                next.keyVersion());

        assertThat(updated).isZero();
        assertThat(codeOf(a)).isEqualTo("2222");
    }

    /** 실제 리포지토리를 쓰되 조건부 UPDATE가 행을 바꾸기 직전에 끼어드는 백필(@MockitoBean 없이 컨텍스트 하나 유지) */
    private PersonalCodeBackfill backfillWith(AuthIdentityRepository repository) {
        return new PersonalCodeBackfill(academies, users, repository, reader, cipher, hasher, transactionManager);
    }

    /** method가 identityId 행에 처음 불릴 때 그 직전에 between을 실행하고 실제 리포지토리로 넘긴다 */
    private AuthIdentityRepository interceptBefore(String method, long identityId, Runnable between) {
        boolean[] done = {false};
        return (AuthIdentityRepository) java.lang.reflect.Proxy.newProxyInstance(
                AuthIdentityRepository.class.getClassLoader(),
                new Class<?>[] {AuthIdentityRepository.class},
                (proxy, m, args) -> {
                    if (m.getName().equals(method) && !done[0] && args[0].equals(identityId)) {
                        done[0] = true;
                        between.run();
                    }
                    try {
                        return m.invoke(identities, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** V23 이전처럼 해시만 있는 행 */
    private long hashOnly(String name, String code) {
        long id = data.student(academyId, name);
        jdbc.update(
                "insert into auth_identity (user_id, provider, identifier, issued_at) values (?, 'personal_code', ?, ?)",
                id,
                hasher.hash(academyId, code),
                java.sql.Timestamp.from(NOW));
        return id;
    }

    /** 앱 경로(Store)로 쓴 행 */
    private long written(String name, String code) {
        long id = data.student(academyId, name);
        codeStore.write(academyId, id, code, NOW);
        em.flush();
        em.clear(); // 뒤이은 JDBC 변경을 백필이 캐시된 엔티티 대신 DB에서 읽게
        return id;
    }

    /** 옛 키(버전 1)로 암호화된 행 */
    private long oldVersion(String name, String code) {
        PersonalCodeCipher v1 = new PersonalCodeCipher(
                new PersonalCodeKeyProperties(keyProperties.personalCodeKeys(), 1), authProperties);
        long id = data.student(academyId, name);
        SealedCode sealed = v1.seal(id, code);
        jdbc.update(
                "insert into auth_identity (user_id, provider, identifier, code_cipher, code_key_version, issued_at)"
                        + " values (?, 'personal_code', ?, ?, ?, ?)",
                id,
                hasher.hash(academyId, code),
                sealed.bytes(),
                sealed.keyVersion(),
                java.sql.Timestamp.from(NOW));
        return id;
    }

    private Map<String, Object> row(long userId) {
        em.flush();
        em.clear();
        return jdbc.queryForMap(
                "select id, identifier, code_cipher, code_key_version from auth_identity"
                        + " where user_id = ? and provider = 'personal_code'",
                userId);
    }

    private int keyVersionOf(long userId) {
        return ((Number) row(userId).get("code_key_version")).intValue();
    }

    /** 복호화한 값. 해시와도 맞는지 확인한다 */
    private String codeOf(long userId) {
        Map<String, Object> r = row(userId);
        String code = cipher.open(
                userId, new SealedCode((byte[]) r.get("code_cipher"), ((Number) r.get("code_key_version")).intValue()));
        assertThat(hasher.hash(academyId, code)).isEqualTo(r.get("identifier"));
        return code;
    }
}
