package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.academy.api.AcademyOpening;
import com.jglearning.jg4seasons.academy.api.AcademyRegistry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 개인 코드 암호문 일회성 작업(ADR 0054). 실행기({@link PersonalCodeBackfillConfig})가 모드 하나를 부르고 끝난다. 학원마다 트랜잭션 하나, 대상은 그 학원
 * 학생 전부(퇴원 포함 — 다시 들어오면 카드가 필요).
 *
 * <ul>
 *   <li>fill: 암호문이 없거나 풀리지 않거나 HMAC이 어긋난 행을, 학원 해시 표(0000~9999)로 코드를 되찾아 다시 채운다. 이미 맞는 행은 건드리지 않아 다시 돌려도
 *       같다. 되찾지 못한 행(형식 밖 값으로 DB를 직접 고친 행 등)은 그대로 두고 학생 id를 돌려준다
 *   <li>verify: 암호문 없음·어긋남 건수와 학생 id, 활성 버전이 아닌 행 수. 예외로 멈추지 않는다
 *   <li>rewrap: 활성 버전이 아닌 행을 옛 키로 풀어 활성 키로 다시 암호화. 풀리지 않거나 어긋난 행은 건너뛰고 학생 id(fill 대상)
 * </ul>
 *
 * <p>쓰기는 조건부 UPDATE(fill은 identifier가 그대로일 때, rewrap은 identifier와 옛 암호문이 그대로일 때) — 읽은 뒤 앱이 재발급한 행은 덮지 않는다. 해시는
 * 바꾸지 않는다. 평문 코드는 로그·결과에 없다.
 */
@Service
class PersonalCodeBackfill {

    private static final Logger log = LoggerFactory.getLogger(PersonalCodeBackfill.class);

    /**
     * @param unresolvedUserIds 해시 표에 없어 채우지 못한 학생
     * @param unreadable 채우기 전 읽을 수 없던 행의 이유별 건수. 첫 fill에서는 MISSING만 나와야 정상이고, TAMPERED·UNKNOWN_KEY_VERSION은
     *     키 설정을 먼저 의심한다
     */
    record FillResult(
            int checked,
            int filled,
            int changedMeanwhile,
            List<Long> unresolvedUserIds,
            Map<PersonalCodeReader.Problem, Integer> unreadable) {

        FillResult {
            unresolvedUserIds = List.copyOf(unresolvedUserIds);
            unreadable = Map.copyOf(unreadable);
        }

        /** 키 설정 문제로 보이는 이유(태그 실패·모르는 키 버전)의 건수 */
        int keySuspect() {
            return unreadable.getOrDefault(PersonalCodeReader.Problem.TAMPERED, 0)
                    + unreadable.getOrDefault(PersonalCodeReader.Problem.UNKNOWN_KEY_VERSION, 0);
        }
    }

    /**
     * @param missingUserIds 암호문 없음
     * @param mismatchedUserIds 풀리지 않음(모르는 키 버전·태그 실패) 또는 HMAC 어긋남
     * @param notActiveVersion 맞지만 활성 키 버전이 아닌 행 수(rewrap 대상, 참고)
     */
    record VerifyResult(int total, List<Long> missingUserIds, List<Long> mismatchedUserIds, int notActiveVersion) {

        /** 모든 행에 해시와 일치하는 암호문이 있다 */
        VerifyResult {
            missingUserIds = List.copyOf(missingUserIds);
            mismatchedUserIds = List.copyOf(mismatchedUserIds);
        }

        boolean ok() {
            return missingUserIds.isEmpty() && mismatchedUserIds.isEmpty();
        }
    }

    /** @param skippedUserIds 풀리지 않거나 HMAC이 어긋나 건너뛴 학생(fill로 고친다) */
    record RewrapResult(int rewrapped, int changedMeanwhile, List<Long> skippedUserIds) {

        RewrapResult {
            skippedUserIds = List.copyOf(skippedUserIds);
        }
    }

    private final AcademyRegistry academies;
    private final UserRepository users;
    private final AuthIdentityRepository identities;
    private final PersonalCodeReader reader;
    private final PersonalCodeCipher cipher;
    private final PersonalCodeHasher hasher;
    private final TransactionTemplate tx;

    PersonalCodeBackfill(
            AcademyRegistry academies,
            UserRepository users,
            AuthIdentityRepository identities,
            PersonalCodeReader reader,
            PersonalCodeCipher cipher,
            PersonalCodeHasher hasher,
            PlatformTransactionManager transactionManager) {
        this.academies = academies;
        this.users = users;
        this.identities = identities;
        this.reader = reader;
        this.cipher = cipher;
        this.hasher = hasher;
        this.tx = new TransactionTemplate(transactionManager);
    }

    FillResult fill() {
        int checked = 0;
        int filled = 0;
        int changed = 0;
        List<Long> unresolved = new ArrayList<>();
        Map<PersonalCodeReader.Problem, Integer> unreadable = new EnumMap<>(PersonalCodeReader.Problem.class);
        for (long academyId : academyIds()) {
            FillResult one = tx.execute(status -> fillAcademy(academyId));
            // 학원마다 커밋하니 진행도 학원마다 남긴다: 중간 학원에서 멈춰도 앞 학원 결과가 로그에 있다
            log.info(
                    "personal code backfill fill: academyId={} checked={} filled={} changedMeanwhile={} unresolved={} unreadable={}",
                    academyId,
                    one.checked(),
                    one.filled(),
                    one.changedMeanwhile(),
                    one.unresolvedUserIds(),
                    one.unreadable());
            one.unreadable().forEach((problem, count) -> unreadable.merge(problem, count, Integer::sum));
            checked += one.checked();
            filled += one.filled();
            changed += one.changedMeanwhile();
            unresolved.addAll(one.unresolvedUserIds());
        }
        return new FillResult(checked, filled, changed, unresolved, unreadable);
    }

    VerifyResult verify() {
        int total = 0;
        int notActive = 0;
        List<Long> missing = new ArrayList<>();
        List<Long> mismatched = new ArrayList<>();
        for (long academyId : academyIds()) {
            List<AuthIdentity> rows = tx.execute(status -> codesOf(academyId));
            for (AuthIdentity row : rows) {
                total++;
                PersonalCodeReader.Reading reading = reader.read(academyId, row);
                if (reading.problem() == PersonalCodeReader.Problem.MISSING) {
                    missing.add(row.getUserId());
                } else if (!reading.readable()) {
                    mismatched.add(row.getUserId());
                } else if (row.sealedCode().orElseThrow().keyVersion() != cipher.activeVersion()) {
                    notActive++;
                }
            }
        }
        return new VerifyResult(total, missing, mismatched, notActive);
    }

    RewrapResult rewrap() {
        int rewrapped = 0;
        int changed = 0;
        List<Long> skipped = new ArrayList<>();
        for (long academyId : academyIds()) {
            RewrapResult one = tx.execute(status -> rewrapAcademy(academyId));
            log.info(
                    "personal code backfill rewrap: academyId={} rewrapped={} changedMeanwhile={} skipped={}",
                    academyId,
                    one.rewrapped(),
                    one.changedMeanwhile(),
                    one.skippedUserIds());
            rewrapped += one.rewrapped();
            changed += one.changedMeanwhile();
            skipped.addAll(one.skippedUserIds());
        }
        return new RewrapResult(rewrapped, changed, skipped);
    }

    private FillResult fillAcademy(long academyId) {
        List<AuthIdentity> rows = codesOf(academyId);
        Map<String, String> table = null;
        int filled = 0;
        int changed = 0;
        List<Long> unresolved = new ArrayList<>();
        Map<PersonalCodeReader.Problem, Integer> unreadable = new EnumMap<>(PersonalCodeReader.Problem.class);
        for (AuthIdentity row : rows) {
            PersonalCodeReader.Reading reading = reader.read(academyId, row);
            if (reading.readable()) {
                continue;
            }
            unreadable.merge(reading.problem(), 1, Integer::sum);
            if (table == null) {
                table = hasher.table(academyId); // 고칠 행이 있는 학원만 1만 번
            }
            String code = table.get(row.identifier());
            if (code == null) {
                unresolved.add(row.getUserId());
                continue;
            }
            SealedCode sealed = cipher.seal(row.getUserId(), code);
            int updated = identities.fillCodeCipher(row.getId(), row.identifier(), sealed.bytes(), sealed.keyVersion());
            if (updated == 1) {
                filled++;
            } else {
                changed++;
            }
        }
        return new FillResult(rows.size(), filled, changed, unresolved, unreadable);
    }

    private RewrapResult rewrapAcademy(long academyId) {
        int rewrapped = 0;
        int changed = 0;
        List<Long> skipped = new ArrayList<>();
        for (AuthIdentity row : codesOf(academyId)) {
            SealedCode old = row.sealedCode().orElse(null);
            if (old == null || old.keyVersion() == cipher.activeVersion()) {
                continue; // 암호문 없음은 fill, 활성 버전은 할 일 없음
            }
            PersonalCodeReader.Reading reading = reader.read(academyId, row);
            if (!reading.readable()) {
                skipped.add(row.getUserId());
                continue;
            }
            SealedCode next = cipher.seal(row.getUserId(), reading.code());
            int updated = identities.rewrapCodeCipher(
                    row.getId(), row.identifier(), old.bytes(), next.bytes(), next.keyVersion());
            if (updated == 1) {
                rewrapped++;
            } else {
                changed++;
            }
        }
        return new RewrapResult(rewrapped, changed, skipped);
    }

    private List<AuthIdentity> codesOf(long academyId) {
        List<Long> students = users.findIdsByAcademyIdAndRole(academyId, UserRole.STUDENT);
        if (students.isEmpty()) {
            return List.of();
        }
        return identities.findByUserIdInAndProvider(students, AuthProvider.PERSONAL_CODE);
    }

    private List<Long> academyIds() {
        return academies.openings().stream().map(AcademyOpening::id).toList();
    }
}
