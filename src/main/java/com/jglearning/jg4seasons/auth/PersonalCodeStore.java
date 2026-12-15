package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 코드를 쓰는 유일한 길(ADR 0054): 로그인 확인용 HMAC과 다시 보기용 AES-GCM 암호문을 한 트랜잭션에서 함께 쓴다. 학생 등록·명단 가져오기·여러 명
 * 재발급·한 명 재발급·로컬 개발 시드가 모두 이 메서드를 부른다 — 해시만 바뀌어 암호문과 어긋나는 길을 남기지 않으려고(어긋나면 반 카드에 옛 번호가 찍힌다).
 *
 * <p>학원 안 고유 확인·무작위 고르기·refresh 끊기는 부르는 쪽 일이다. auth 밖 모듈은 모듈 규칙상 이 클래스를 부를 수 없고, public인 이유는 같은 모듈의
 * 하위 패키지(devseed)가 부르기 때문이다. auth 안에서도 {@link AuthIdentity}의 개인 코드 생성·재발급은 여기서만 부른다(ArchitectureTest.개인_코드_쓰기는_PersonalCodeStore만_부른다).
 */
@Component
public class PersonalCodeStore {

    private final AuthIdentityRepository identities;
    private final PersonalCodeHasher hasher;
    private final PersonalCodeCipher cipher;

    PersonalCodeStore(AuthIdentityRepository identities, PersonalCodeHasher hasher, PersonalCodeCipher cipher) {
        this.identities = identities;
        this.hasher = hasher;
        this.cipher = cipher;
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
}
