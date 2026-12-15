package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 코드 저장소(ADR 0054). 쓰기는 이 클래스의 write 하나뿐이다: 로그인 확인용 HMAC과 다시 보기용 AES-GCM 암호문을 한 트랜잭션에서 함께 쓴다. 학생
 * 등록·명단 가져오기·여러 명 재발급·한 명 재발급·로컬 개발 시드가 모두 이 메서드를 부른다 — 해시만 바뀌어 암호문과 어긋나는 길을 남기지 않으려고(어긋나면 반
 * 카드에 옛 번호가 찍힌다). 반 카드 다시 보기는 readAll.
 *
 * <p>학원 안 고유 확인·무작위 고르기·refresh 끊기는 부르는 쪽 일이다. auth 밖 모듈은 모듈 규칙상 이 클래스를 부를 수 없고, public인 이유는 같은 모듈의
 * 하위 패키지(devseed)가 write를 부르기 때문이다(평문을 돌려주는 readAll은 패키지 전용). auth 안에서도 {@link AuthIdentity}의 개인 코드 생성·재발급은
 * 여기서만 부른다(ArchitectureTest.개인_코드_쓰기는_PersonalCodeStore만_부른다).
 */
@Component
public class PersonalCodeStore {

    private static final Logger log = LoggerFactory.getLogger(PersonalCodeStore.class);

    private final AuthIdentityRepository identities;
    private final PersonalCodeHasher hasher;
    private final PersonalCodeCipher cipher;
    private final PersonalCodeReader reader;

    PersonalCodeStore(
            AuthIdentityRepository identities,
            PersonalCodeHasher hasher,
            PersonalCodeCipher cipher,
            PersonalCodeReader reader) {
        this.identities = identities;
        this.hasher = hasher;
        this.cipher = cipher;
        this.reader = reader;
    }

    /**
     * 그 학생의 개인 코드를 code로 둔다: 행이 없으면 새로, 있으면 바꾼다. 해시·암호문·키 버전·발급 시각을 한 번에.
     *
     * @param code 숫자 4자리(아니면 IllegalArgumentException — 사용자 입력은 요청 검사가 먼저 막는다)
     */
    @Transactional
    public void write(long academyId, long userId, String code, Instant issuedAt) {
        PersonalCodes.requireFormat(code);
        String hash = hasher.hash(academyId, code);
        SealedCode sealed = cipher.seal(userId, code);
        Optional<AuthIdentity> existing = identities.findByUserIdAndProvider(userId, AuthProvider.PERSONAL_CODE);
        if (existing.isPresent()) {
            existing.get().reissuePersonalCode(hash, sealed, issuedAt);
        } else {
            identities.save(AuthIdentity.personalCode(userId, hash, sealed, issuedAt));
        }
    }

    /**
     * 그 학원 학생들의 평문 코드(다시 보기). 개인 코드 행이 없거나, 암호문이 없거나, 풀리지 않거나, 로그인 해시와 어긋나면 그 학생은 결과에 없다 — 학생 id와 이유
     * 종류만 WARN(평문 없음), 예외로 멈추지 않는다(한 학생 때문에 반 카드 전체가 500이 되지 않게).
     *
     * @param userIds 호출자가 그 학원 학생으로 거른 id
     */
    @Transactional(readOnly = true)
    Map<Long, String> readAll(long academyId, Collection<Long> userIds) {
        Map<Long, String> codes = new HashMap<>();
        if (userIds.isEmpty()) {
            return codes;
        }
        Map<Long, AuthIdentity> rows = new HashMap<>();
        identities
                .findByUserIdInAndProvider(userIds, AuthProvider.PERSONAL_CODE)
                .forEach(row -> rows.put(row.getUserId(), row));
        Map<String, Integer> unreadable = new TreeMap<>();
        for (Long userId : userIds) {
            AuthIdentity row = rows.get(userId);
            if (row == null) {
                log.warn("personal code view: academyId={} studentId={} reason=NO_IDENTITY", academyId, userId);
                unreadable.merge("NO_IDENTITY", 1, Integer::sum);
                continue;
            }
            PersonalCodeReader.Reading reading = reader.read(academyId, row);
            if (reading.readable()) {
                codes.put(userId, reading.code());
            } else {
                log.warn(
                        "personal code view: academyId={} studentId={} reason={}",
                        academyId,
                        userId,
                        reading.problem());
                unreadable.merge(reading.problem().name(), 1, Integer::sum);
            }
        }
        // 태그 실패·모르는 키 버전은 데이터보다 키 설정 문제일 가능성이 크다. 화면은 "그 학생만 재발급"으로 안내하니
        // 반 전원이 이렇게 나오면 운영자가 먼저 알아채도록 요청당 한 줄 ERROR(ADR 0054)
        if (unreadable.containsKey(PersonalCodeReader.Problem.TAMPERED.name())
                || unreadable.containsKey(PersonalCodeReader.Problem.UNKNOWN_KEY_VERSION.name())) {
            log.error(
                    "personal code view: academyId={} unreadable={} of {} {} - check personal code key settings",
                    academyId,
                    userIds.size() - codes.size(),
                    userIds.size(),
                    unreadable);
        }
        return codes;
    }
}
