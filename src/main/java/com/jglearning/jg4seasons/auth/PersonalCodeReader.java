package com.jglearning.jg4seasons.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 저장된 개인 코드 암호문을 풀고, 푼 값의 HMAC이 로그인 확인용 해시(identifier)와 같을 때만 평문으로 인정한다(ADR 0054). 반 카드 조회와 백필(fill·verify·
 * rewrap)이 같은 판정을 쓴다. 어긋남은 예외로 던지지 않고 {@link Problem}으로 돌려준다 — 한 학생 때문에 반 전체 조회나 백필이 멈추지 않게.
 */
@Component
class PersonalCodeReader {

    /** 평문으로 인정하지 않는 이유. 로그에는 이 이름과 학생 id만 남긴다 */
    enum Problem {
        /** 암호문 없음(V23 이전 행, 백필 전) */
        MISSING,
        /** 설정에 없는 키 버전 */
        UNKNOWN_KEY_VERSION,
        /** 태그 검증 실패(다른 행에서 옮겨 붙임·변조·다른 키) */
        TAMPERED,
        /** 풀렸지만 HMAC이 identifier와 다름(옛 버전 앱이나 DB 직접 수정으로 해시만 바뀜) */
        HASH_MISMATCH
    }

    /** code와 problem 중 하나만 있다 */
    record Reading(String code, Problem problem) {

        Reading {
            if ((code == null) == (problem == null)) {
                throw new IllegalArgumentException("Reading은 코드와 실패 이유 중 하나만 가진다"); // 값은 넣지 않음
            }
        }

        static Reading ok(String code) {
            return new Reading(code, null);
        }

        static Reading failed(Problem problem) {
            return new Reading(null, problem);
        }

        boolean readable() {
            return problem == null;
        }

        /** 평문을 찍지 않는다 */
        @Override
        public String toString() {
            return readable() ? "Reading[ok]" : "Reading[" + problem + "]";
        }
    }

    private final PersonalCodeCipher cipher;
    private final PersonalCodeHasher hasher;

    PersonalCodeReader(PersonalCodeCipher cipher, PersonalCodeHasher hasher) {
        this.cipher = cipher;
        this.hasher = hasher;
    }

    /** @param academyId 그 학생의 학원(HMAC 입력이 academyId:code라 학원이 다르면 HASH_MISMATCH) */
    Reading read(long academyId, AuthIdentity identity) {
        Optional<SealedCode> sealed = identity.sealedCode();
        if (sealed.isEmpty()) {
            return Reading.failed(Problem.MISSING);
        }
        String code;
        try {
            code = cipher.open(identity.getUserId(), sealed.get());
        } catch (PersonalCodeUnreadableException e) {
            return Reading.failed(
                    e.reason() == PersonalCodeUnreadableException.Reason.UNKNOWN_KEY_VERSION
                            ? Problem.UNKNOWN_KEY_VERSION
                            : Problem.TAMPERED);
        }
        boolean same = MessageDigest.isEqual(
                hasher.hash(academyId, code).getBytes(StandardCharsets.US_ASCII),
                identity.identifier().getBytes(StandardCharsets.US_ASCII));
        return same ? Reading.ok(code) : Reading.failed(Problem.HASH_MISMATCH);
    }
}
