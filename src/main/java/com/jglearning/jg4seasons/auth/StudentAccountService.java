package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import com.jglearning.jg4seasons.auth.api.AccountStatus;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.NewStudent;
import com.jglearning.jg4seasons.auth.api.PersonalCodeCard;
import com.jglearning.jg4seasons.auth.api.PersonalCodes;
import com.jglearning.jg4seasons.auth.api.StudentAccount;
import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import com.jglearning.jg4seasons.auth.api.StudentChange;
import com.jglearning.jg4seasons.auth.api.StudentChangeResult;
import com.jglearning.jg4seasons.auth.api.StudentRoster;
import com.jglearning.jg4seasons.auth.api.WithdrawnPage;
import com.jglearning.jg4seasons.auth.api.WithdrawnStudent;
import com.jglearning.jg4seasons.auth.token.RefreshTokenService;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 학생 계정과 개인 코드(ADR-22). 평문 코드는 IssuedCode로 돌려줄 뿐 필드·로그에 남기지 않는다.
 *
 * <p>코드 고르기: 한 묶음에서 이미 낸 코드와 묶음 학생들의 옛 코드, 그 학원에서 지금 쓰는 코드(HMAC으로 확인)를 피한다 — 옛 코드가 같은 묶음의 다른 학생에게
 * 넘어가면 새어 나간 옛 코드로 그 학생 계정에 들어갈 수 있다. 등록 때 지정한 코드(ADR 0050)는 무작위 발급 전에 학원 사용 여부를 확인하고 무작위가 피하게
 * 예약한다. 해시·암호문 쓰기는 모두 PersonalCodeStore.write(ADR 0054). refresh 끊기(killAllOf)는 영속성 컨텍스트를 비우므로 엔티티 변경을 다 끝낸 뒤 마지막에 부른다.
 */
@Service
@Transactional
class StudentAccountService implements StudentAccounts {

    static final int NAME_MAX = 30;
    static final int SCHOOL_MAX = 50;
    static final int GRADE_MAX = 10;

    private final UserRepository users;
    private final AuthIdentityRepository identities;
    private final PersonalCodeHasher hasher;
    private final RefreshTokenService refreshTokens;
    private final PersonalCodeGenerator generator;
    private final PersonalCodeStore codeStore;
    private final Clock clock;

    StudentAccountService(
            UserRepository users,
            AuthIdentityRepository identities,
            PersonalCodeHasher hasher,
            RefreshTokenService refreshTokens,
            PersonalCodeGenerator generator,
            PersonalCodeStore codeStore,
            Clock clock) {
        this.users = users;
        this.identities = identities;
        this.hasher = hasher;
        this.refreshTokens = refreshTokens;
        this.generator = generator;
        this.codeStore = codeStore;
        this.clock = clock;
    }

    @Override
    public List<IssuedCode> create(long academyId, List<NewStudent> students) {
        // 하나라도 틀리면 아무도 만들지 않게 먼저 모두 정리한다
        List<NewStudent> cleaned = students.stream()
                .map(s -> new NewStudent(
                        name(s.name()),
                        optional(s.school(), "school", SCHOOL_MAX),
                        optional(s.grade(), "grade", GRADE_MAX),
                        s.personalCode()))
                .toList();
        // 지정 코드(ADR 0050)는 저장 전에 모두 확인하고 예약한다 — 앞 학생의 무작위 값이 뒤 학생의 지정 값을 가져가지 않게
        Set<String> chosenHashes = new HashSet<>();
        List<Integer> taken = new ArrayList<>();
        for (int i = 0; i < cleaned.size(); i++) {
            String chosen = cleaned.get(i).personalCode();
            if (chosen == null) {
                continue;
            }
            String hash = hasher.hash(academyId, chosen);
            if (!chosenHashes.add(hash)) {
                // 요청 안 중복은 호출자가 400으로 먼저 막는다 — 여기 오면 호출자 버그
                throw new IllegalArgumentException("같은 묶음에 같은 개인 코드를 지정했다");
            }
            if (identities.existsByProviderAndIdentifier(AuthProvider.PERSONAL_CODE, hash)) {
                taken.add(i);
            }
        }
        if (!taken.isEmpty()) {
            throw new ApiException(AuthErrorCode.PERSONAL_CODE_TAKEN, "이미 쓰고 있는 개인 코드예요. 다른 번호를 골라 주세요")
                    .with("indexes", List.copyOf(taken));
        }
        Instant now = issuedAt();
        CodePicker picker = new CodePicker(academyId, chosenHashes);
        List<IssuedCode> issued = new ArrayList<>(cleaned.size());
        for (NewStudent student : cleaned) {
            User user = users.save(User.student(academyId, student.name(), student.school(), student.grade()));
            String code = student.personalCode() != null ? student.personalCode() : picker.next();
            codeStore.write(academyId, user.getId(), code, now);
            issued.add(new IssuedCode(user.getId(), user.getName(), code));
        }
        return issued;
    }

    @Override
    public List<IssuedCode> regenerate(long academyId, List<Long> requested) {
        // 같은 id를 두 번 발급하면 첫 평문은 이미 무효다 — 첫 순서만 남긴다
        List<Long> studentIds = List.copyOf(new LinkedHashSet<>(requested));
        Map<Long, User> found = studentsById(academyId, studentIds);
        if (found.size() != studentIds.size()) {
            throw notFound();
        }
        Map<Long, AuthIdentity> codes =
                identities.findByUserIdInAndProvider(found.keySet(), AuthProvider.PERSONAL_CODE).stream()
                        .collect(Collectors.toMap(AuthIdentity::getUserId, Function.identity()));
        Set<String> oldHashes =
                codes.values().stream().map(AuthIdentity::identifier).collect(Collectors.toSet());
        CodePicker picker = new CodePicker(academyId, oldHashes);
        Instant now = issuedAt();
        List<IssuedCode> issued = new ArrayList<>(studentIds.size());
        for (Long id : studentIds) {
            String code = picker.next();
            codeStore.write(academyId, id, code, now);
            issued.add(new IssuedCode(id, found.get(id).getName(), code));
        }
        // 마지막에: killAllOf는 flush 뒤 영속성 컨텍스트를 비운다
        studentIds.forEach(refreshTokens::killAllOf);
        return issued;
    }

    @Override
    public IssuedCode regenerateAs(long academyId, long studentId, String personalCode) {
        PersonalCodes.requireFormat(personalCode);
        User user = users.findByAcademyIdAndId(academyId, studentId)
                .filter(StudentAccountService::isStudent)
                .orElseThrow(StudentAccountService::notFound);
        String hash = hasher.hash(academyId, personalCode);
        // 그 학생의 지금 번호도 여기 걸린다 — 재발급은 새 번호(ADR 0050)
        if (identities.existsByProviderAndIdentifier(AuthProvider.PERSONAL_CODE, hash)) {
            throw new ApiException(AuthErrorCode.PERSONAL_CODE_TAKEN, "이미 쓰고 있는 개인 코드예요. 다른 번호를 골라 주세요");
        }
        codeStore.write(academyId, studentId, personalCode, issuedAt());
        IssuedCode issued = new IssuedCode(studentId, user.getName(), personalCode);
        refreshTokens.killAllOf(studentId); // 마지막에(영속성 컨텍스트를 비운다)
        return issued;
    }

    @Override
    @Transactional(readOnly = true)
    public StudentAccount find(long academyId, long studentId) {
        User user = users.findByAcademyIdAndId(academyId, studentId)
                .filter(StudentAccountService::isStudent)
                .orElseThrow(StudentAccountService::notFound);
        return toAccount(user, identities.findByUserIdAndProvider(user.getId(), AuthProvider.PERSONAL_CODE));
    }

    @Override
    public List<PersonalCodeCard> personalCodes(long academyId, Collection<Long> studentIds) {
        if (studentIds.isEmpty()) {
            return List.of();
        }
        List<User> found =
                users.findByAcademyIdAndRoleAndIdInOrderByNameAscIdAsc(academyId, UserRole.STUDENT, studentIds);
        Map<Long, String> codes =
                codeStore.readAll(academyId, found.stream().map(User::getId).toList());
        return found.stream()
                .map(u -> new PersonalCodeCard(u.getId(), u.getName(), codes.get(u.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentAccount> findAll(long academyId, Collection<Long> studentIds) {
        if (studentIds.isEmpty()) {
            return List.of();
        }
        return toAccounts(
                users.findByAcademyIdAndRoleAndIdInOrderByNameAscIdAsc(academyId, UserRole.STUDENT, studentIds));
    }

    @Override
    @Transactional(readOnly = true)
    public StudentRoster roster(long academyId, Collection<Long> candidateIds) {
        List<StudentAccount> accounts = findAll(academyId, candidateIds);
        return new StudentRoster(
                accounts,
                AcademyStudents.of(
                        academyId, accounts.stream().map(StudentAccount::id).toList()));
    }

    @Override
    public StudentChangeResult change(long academyId, long studentId, long actorId, StudentChange change) {
        User user = users.findByAcademyIdAndIdForUpdate(academyId, studentId)
                .filter(StudentAccountService::isStudent)
                .orElseThrow(StudentAccountService::notFound);
        change.name().map(StudentAccountService::name).ifPresent(user::rename);
        // optional()은 빈 문자열을 null로 — 지우기
        change.school().ifPresent(s -> user.changeSchool(optional(s, "school", SCHOOL_MAX)));
        change.grade().ifPresent(g -> user.changeGrade(optional(g, "grade", GRADE_MAX)));
        // 상태는 조건부 UPDATE로만(ADR 0057): 바뀐 행 수가 곧 "이번에 바뀌었나". UPDATE가 위 변경을 flush하고 영속성 컨텍스트를 비우므로
        // 이 뒤로 user를 쓰지 않고 다시 읽는다
        boolean deactivated = change.status()
                .filter(status -> status == AccountStatus.INACTIVE)
                .map(status -> users.withdrawStudent(academyId, studentId, issuedAt(), actorId) == 1)
                .orElse(false);
        boolean reactivated = change.status()
                .filter(status -> status == AccountStatus.ACTIVE)
                .map(status -> users.reinstateStudent(academyId, studentId) == 1)
                .orElse(false);
        User current = change.status().isPresent()
                ? users.findByAcademyIdAndId(academyId, studentId).orElseThrow(StudentAccountService::notFound)
                : user;
        StudentAccount account =
                toAccount(current, identities.findByUserIdAndProvider(studentId, AuthProvider.PERSONAL_CODE));
        if (deactivated) {
            refreshTokens.killAllOf(studentId); // 마지막에(영속성 컨텍스트를 비운다)
        }
        return new StudentChangeResult(account, deactivated, reactivated);
    }

    @Override
    @Transactional(readOnly = true)
    public WithdrawnPage withdrawn(long academyId, int page, int size) {
        List<User> rows = users.findWithdrawnStudents(academyId, PageRequest.of(page, size));
        Set<Long> actorIds = rows.stream()
                .map(User::getDeactivatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> actorNames = actorIds.isEmpty()
                ? Map.of()
                : users.findByAcademyIdAndIdIn(academyId, actorIds).stream()
                        .collect(Collectors.toMap(User::getId, User::getName));
        List<WithdrawnStudent> items = rows.stream()
                .map(u -> new WithdrawnStudent(
                        u.getId(),
                        u.getName(),
                        Optional.ofNullable(u.getSchool()),
                        Optional.ofNullable(u.getGrade()),
                        Optional.ofNullable(u.getDeactivatedAt()),
                        Optional.ofNullable(u.getDeactivatedBy())
                                .filter(actorNames::containsKey)
                                .map(id -> new WithdrawnStudent.Actor(id, actorNames.get(id)))))
                .toList();
        return new WithdrawnPage(users.countWithdrawnStudents(academyId), items);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentAccount> searchByName(long academyId, String namePart) {
        return toAccounts(users.findTop50ByAcademyIdAndRoleAndNameContainingOrderByNameAscIdAsc(
                academyId, UserRole.STUDENT, searchPart(namePart)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentAccount> searchByName(long academyId, String namePart, Collection<Long> amongIds) {
        String part = searchPart(namePart);
        if (amongIds.isEmpty()) {
            return List.of();
        }
        return toAccounts(users.findTop50ByAcademyIdAndRoleAndNameContainingAndIdInOrderByNameAscIdAsc(
                academyId, UserRole.STUDENT, part, Set.copyOf(amongIds)));
    }

    private static String searchPart(String namePart) {
        String part = namePart == null ? "" : namePart.strip();
        if (part.isEmpty()) {
            throw ApiException.validation("name", "이름을 입력해 주세요");
        }
        return part;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentAccount> findActiveByNames(long academyId, Collection<String> names) {
        Set<String> cleaned = names.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toCollection(TreeSet::new));
        if (cleaned.isEmpty()) {
            return List.of();
        }
        return toAccounts(users.findByAcademyIdAndRoleAndStatusAndNameInOrderByIdAsc(
                academyId, UserRole.STUDENT, UserStatus.ACTIVE, cleaned));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> studentIds(long academyId) {
        return users.findIdsByAcademyIdAndRole(academyId, UserRole.STUDENT);
    }

    /** 한 요청 안에서 코드를 고른다: 이미 낸 코드·피할 저장값·학원에서 쓰는 코드를 피한다 */
    private final class CodePicker {
        private final long academyId;
        private final Set<String> avoidHashes;

        CodePicker(long academyId, Set<String> avoidHashes) {
            this.academyId = academyId;
            this.avoidHashes = new HashSet<>(avoidHashes);
        }

        String next() {
            String code = generator.next(candidate -> {
                String hash = hasher.hash(academyId, candidate);
                return avoidHashes.contains(hash)
                        || identities.existsByProviderAndIdentifier(AuthProvider.PERSONAL_CODE, hash);
            });
            avoidHashes.add(hasher.hash(academyId, code));
            return code;
        }
    }

    private Map<Long, User> studentsById(long academyId, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return users
                .findByAcademyIdAndRoleAndIdInOrderByNameAscIdAsc(academyId, UserRole.STUDENT, new LinkedHashSet<>(ids))
                .stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
    }

    private List<StudentAccount> toAccounts(List<User> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, AuthIdentity> codes = identities
                .findByUserIdInAndProvider(found.stream().map(User::getId).toList(), AuthProvider.PERSONAL_CODE)
                .stream()
                .collect(Collectors.toMap(AuthIdentity::getUserId, Function.identity()));
        return found.stream()
                .map(user -> toAccount(user, Optional.ofNullable(codes.get(user.getId()))))
                .toList();
    }

    private static StudentAccount toAccount(User user, Optional<AuthIdentity> code) {
        return new StudentAccount(
                user.getId(),
                user.getName(),
                user.getSchool(),
                user.getGrade(),
                user.isActive() ? AccountStatus.ACTIVE : AccountStatus.INACTIVE,
                code.map(AuthIdentity::getIssuedAt).orElse(null),
                user.getLastLoginAt());
    }

    /** 학생 계정 관리·교사 쪽 목록은 STUDENT만 — 미리보기 학생(ADR 0047)이 명단·검색·집계에서 빠지는 근거. actsAsStudent로 바꾸지 않는다 */
    private static boolean isStudent(User user) {
        return user.getRole() == UserRole.STUDENT;
    }

    /** DATETIME은 초 단위 반올림 — 내림해 저장해 실제보다 늦은 시각이 되지 않게 */
    private Instant issuedAt() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static String name(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw ApiException.validation("name", "이름은 1~" + NAME_MAX + "자예요");
        }
        return name;
    }

    /** 앞뒤 공백 제거, 비면 null */
    private static String optional(String raw, String field, int max) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        if (value.length() > max) {
            throw ApiException.validation(field, max + "자 이하예요");
        }
        return value;
    }

    private static ApiException notFound() {
        // 다른 학원 학생·교사 id·없는 id — 존재를 드러내지 않게 404(API 명세 §0.3)
        return new ApiException(CommonErrorCode.NOT_FOUND, "학생을 찾을 수 없어요");
    }
}
