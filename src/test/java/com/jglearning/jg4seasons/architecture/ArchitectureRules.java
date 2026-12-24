package com.jglearning.jg4seasons.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.auth.api.PreviewSessions;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;
import com.jglearning.jg4seasons.clazz.api.ClassSchedules;
import com.jglearning.jg4seasons.infra.persistence.AcademyScoped;
import com.jglearning.jg4seasons.infra.persistence.AcademyScopedRepository;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaGenericArrayType;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.JavaWildcardType;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Parameter;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.ListCrudRepository;
import org.springframework.data.repository.PagingAndSortingRepository;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.QueryByExampleExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/** CLAUDE.md §9.1의 아키텍처 규칙. 실제 코드(ArchitectureTest)와 위반 예제(ArchitectureRulesFixtureTest)에 함께 쓴다. */
final class ArchitectureRules {

    static final List<String> MODULES = List.of(
            "academy",
            "auth",
            "clazz",
            "content",
            "listening",
            "words",
            "wordtest",
            "talk",
            "teacher",
            "admin",
            "system",
            "usage",
            "infra");

    private static final String SHARED_MODULE = "infra";
    private static final String ACADEMY_ID = "academyId";
    private static final Set<String> SAVE_METHODS = Set.of("save", "saveAll", "saveAndFlush");
    private static final Set<String> TIME_TYPES = Set.of(
            Instant.class.getName(),
            LocalDate.class.getName(),
            LocalDateTime.class.getName(),
            LocalTime.class.getName(),
            ZonedDateTime.class.getName(),
            OffsetDateTime.class.getName(),
            Year.class.getName(),
            YearMonth.class.getName(),
            MonthDay.class.getName());
    private static final Set<String> SYSTEM_CLOCK_FACTORIES = Set.of("systemUTC", "systemDefaultZone", "system");

    /** 학원 조건 없는 메서드(findById·findAll 등)를 물려주는 Spring Data 인터페이스. */
    private static final List<Class<?>> UNSCOPED_REPOSITORY_TYPES = List.of(
            CrudRepository.class,
            ListCrudRepository.class,
            PagingAndSortingRepository.class,
            QueryByExampleExecutor.class,
            JpaSpecificationExecutor.class);

    /** 리포지토리 규칙을 거치지 않고 쿼리할 수 있는 타입. */
    private static final Class<?>[] DIRECT_DATA_ACCESS_TYPES = {
        EntityManager.class, JdbcTemplate.class, NamedParameterJdbcTemplate.class, JdbcClient.class
    };

    private static final Pattern ACADEMY_ID_PARAMETER_IN_QUERY = Pattern.compile(":academyId\\b");
    private static final Pattern DERIVED_CRITERIA_STARTS_WITH_ACADEMY_ID = Pattern.compile("^AcademyId(?![a-z]).*");
    private static final Pattern DERIVED_OR = Pattern.compile("Or(?=[A-Z])");

    private ArchitectureRules() {}

    static ArchRule controllersDoNotUseRepositories() {
        return noClasses()
                .that()
                .areMetaAnnotatedWith(Controller.class)
                .should()
                .dependOnClassesThat()
                .areAssignableTo(Repository.class)
                .because("컨트롤러는 서비스를 거친다")
                .allowEmptyShould(true);
    }

    /** 핸들러 메서드(@RequestMapping 계열, 접근 제한자 무관)의 반환 타입에 엔티티가 없어야 한다. */
    static ArchRule controllersDoNotReturnEntities() {
        return methods()
                .that()
                .areDeclaredInClassesThat()
                .areMetaAnnotatedWith(Controller.class)
                .and()
                .areMetaAnnotatedWith(RequestMapping.class)
                .should(new ArchCondition<JavaMethod>("엔티티를 반환하지 않는다(제네릭 인자·배열 포함)") {
                    @Override
                    public void check(JavaMethod method, ConditionEvents events) {
                        findEntity(method.getReturnType())
                                .ifPresent(entity -> events.add(SimpleConditionEvent.violated(
                                        method, method.getFullName() + "이(가) 엔티티 " + entity + "을(를) 반환한다")));
                    }
                })
                .allowEmptyShould(true);
    }

    /**
     * 핸들러 메서드(@RequestMapping 계열)마다 접근 규칙(@PermitAll·@RolesAllowed·@DenyAll)이 메서드나 클래스에 있어야 한다. 서버 기동 때도
     * AccessRuleVerifier가 같은 것을 확인한다(규칙 없으면 기동 실패).
     */
    static ArchRule controllerMethodsHaveAccessRule() {
        return methods()
                .that()
                .areDeclaredInClassesThat()
                .areMetaAnnotatedWith(Controller.class)
                .and()
                .areMetaAnnotatedWith(RequestMapping.class)
                .should(new ArchCondition<JavaMethod>("접근 규칙(@PermitAll·@RolesAllowed·@DenyAll)이 있다") {
                    @Override
                    public void check(JavaMethod method, ConditionEvents events) {
                        if (!hasAccessRule(method) && !hasAccessRule(method.getOwner())) {
                            events.add(SimpleConditionEvent.violated(
                                    method,
                                    method.getFullName() + "에 접근 규칙이 없다(메서드나 클래스에 @PermitAll·@RolesAllowed·@DenyAll)"));
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    private static boolean hasAccessRule(com.tngtech.archunit.core.domain.properties.CanBeAnnotated annotated) {
        return annotated.isAnnotatedWith(PermitAll.class)
                || annotated.isAnnotatedWith(RolesAllowed.class)
                || annotated.isAnnotatedWith(DenyAll.class);
    }

    /**
     * 시간은 주입된 Clock에서만. now는 now(Clock)만 허용(now(), now(ZoneId), 메서드 참조 모두 금지). 시스템 Clock은 {base}.infra.time에서만
     * 만든다.
     */
    static ArchRule timeComesOnlyFromInjectedClock(String basePackage) {
        String clockPackage = basePackage + ".infra.time";
        return classes()
                .should(new ArchCondition<JavaClass>("시간은 주입된 Clock으로만 얻는다") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        boolean inClockPackage = javaClass.getPackageName().equals(clockPackage)
                                || javaClass.getPackageName().startsWith(clockPackage + ".");
                        Stream<JavaCodeUnitAccess<?>> accesses = Stream.concat(
                                javaClass.getMethodCallsFromSelf().stream(),
                                javaClass.getMethodReferencesFromSelf().stream());
                        accesses.forEach(access -> {
                            String owner = access.getTargetOwner().getName();
                            String name = access.getName();
                            List<JavaClass> parameters = access.getTarget().getRawParameterTypes();
                            boolean nowWithoutClock = TIME_TYPES.contains(owner)
                                    && name.equals("now")
                                    && !(parameters.size() == 1
                                            && parameters.get(0).isEquivalentTo(Clock.class));
                            boolean systemClock = owner.equals(Clock.class.getName())
                                    && SYSTEM_CLOCK_FACTORIES.contains(name)
                                    && !inClockPackage;
                            if (nowWithoutClock || systemClock) {
                                events.add(SimpleConditionEvent.violated(access, access.getDescription()));
                            }
                        });
                    }
                })
                .allowEmptyShould(true);
    }

    /**
     * 학원 범위 리포지토리: 조건 없는 메서드를 물려주는 인터페이스를 함께 상속하지 않는다. save 계열을 뺀 모든 메서드(상속 포함)는 academyId가 첫
     * 파라미터다. 파생 쿼리는 순서로 값을 묶으므로 이름도 By 바로 뒤가 AcademyId여야 하고 Or 조건이 없어야 한다. @Query는 :academyId를 쓴다.
     */
    static ArchRule academyScopedRepositoryMethodsTakeAcademyId() {
        return classes()
                .that()
                .areInterfaces()
                .and()
                .areAssignableTo(AcademyScopedRepository.class)
                .and()
                .doNotHaveFullyQualifiedName(AcademyScopedRepository.class.getName())
                .should(new ArchCondition<JavaClass>("학원 조건 없는 메서드를 갖지 않는다") {
                    @Override
                    public void check(JavaClass repository, ConditionEvents events) {
                        for (Class<?> unscoped : UNSCOPED_REPOSITORY_TYPES) {
                            if (repository.isAssignableTo(unscoped)) {
                                events.add(SimpleConditionEvent.violated(
                                        repository,
                                        repository.getName() + "이(가) " + unscoped.getSimpleName()
                                                + "을(를) 상속한다(학원 조건 없는 메서드가 생김)"));
                            }
                        }
                        for (JavaMethod method : repository.getAllMethods()) {
                            if (method.getOwner().isEquivalentTo(Object.class)
                                    || SAVE_METHODS.contains(method.getName())) {
                                continue;
                            }
                            academyIdProblems(method)
                                    .forEach(problem -> events.add(SimpleConditionEvent.violated(
                                            method, method.getFullName() + ": " + problem)));
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /** AcademyScoped 엔티티를 다루는 리포지토리는 AcademyScopedRepository를 상속해야 한다. */
    static ArchRule academyScopedEntitiesUseAcademyScopedRepository() {
        return classes()
                .that()
                .areInterfaces()
                .and()
                .areAssignableTo(Repository.class)
                .should(new ArchCondition<JavaClass>("학원 범위 엔티티는 AcademyScopedRepository로만 다룬다") {
                    @Override
                    public void check(JavaClass repository, ConditionEvents events) {
                        if (repository.isAssignableTo(AcademyScopedRepository.class)) {
                            return;
                        }
                        for (JavaType type : repository.getInterfaces()) {
                            if (type instanceof JavaParameterizedType parameterized
                                    && parameterized.toErasure().isAssignableTo(Repository.class)
                                    && !parameterized.getActualTypeArguments().isEmpty()) {
                                JavaClass domain = parameterized
                                        .getActualTypeArguments()
                                        .get(0)
                                        .toErasure();
                                if (domain.isAssignableTo(AcademyScoped.class)) {
                                    events.add(SimpleConditionEvent.violated(
                                            repository,
                                            repository.getName() + "이(가) 학원 범위 엔티티 " + domain.getName()
                                                    + "을(를) AcademyScopedRepository 없이 다룬다"));
                                }
                            }
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /** 다른 모듈은 공개 api 패키지로만 참조한다. infra는 공용이고 다른 모듈을 참조하지 않는다. 모듈 목록에 없는 패키지는 금지. */
    static ArchRule modulesUseOnlyOtherModulesApi(String basePackage) {
        return classes()
                .that()
                .resideInAPackage(basePackage + "..")
                .should(new ArchCondition<JavaClass>("다른 모듈은 공개 api 패키지로만 참조한다(infra는 공용)") {
                    @Override
                    public void check(JavaClass origin, ConditionEvents events) {
                        String originModule = moduleOf(origin.getPackageName(), basePackage);
                        if (originModule == null) {
                            if (!origin.getPackageName().equals(basePackage)) {
                                events.add(SimpleConditionEvent.violated(
                                        origin,
                                        origin.getName() + "이(가) 모듈 목록에 없는 패키지에 있다. MODULES에 추가하거나 기존 모듈로 옮긴다"));
                            }
                            return;
                        }
                        for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                            String targetPackage = dependency.getTargetClass().getPackageName();
                            String targetModule = moduleOf(targetPackage, basePackage);
                            if (targetModule == null
                                    || targetModule.equals(originModule)
                                    || targetModule.equals(SHARED_MODULE)) {
                                continue;
                            }
                            String api = basePackage + "." + targetModule + ".api";
                            boolean viaApi = !originModule.equals(SHARED_MODULE)
                                    && (targetPackage.equals(api) || targetPackage.startsWith(api + "."));
                            if (!viaApi) {
                                events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                            }
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /**
     * EntityManager·JDBC 직접 사용은 `..persistence..` 패키지에서만. 서비스·컨트롤러가 리포지토리 규칙(학원 조건)을 우회해 쿼리하지
     * 못하게 한다. 모듈의 커스텀 리포지토리 구현은 그 모듈의 persistence 패키지에 둔다.
     */
    static ArchRule dataAccessOnlyInPersistencePackages() {
        return noClasses()
                .that()
                .resideOutsideOfPackage("..persistence..")
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(DIRECT_DATA_ACCESS_TYPES)
                .because("데이터 직접 접근은 persistence 패키지에서만 한다(학원 조건 우회 방지)")
                .allowEmptyShould(true);
    }

    static ArchRule contentDoesNotDependOnListening(String basePackage) {
        return noClasses()
                .that()
                .resideInAPackage(basePackage + ".content..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(basePackage + ".listening..")
                .because("listening이 content에 의존한다. 역방향은 순환이 된다")
                .allowEmptyShould(true);
    }

    /**
     * 학원 학생 묶음(AcademyStudents)은 {base}.auth 패키지에서만 만든다. 진도·단어 집계 표에는 학원 칸이 없어 이 묶음이 곧 학원 범위다 — 다른 모듈이 확인하지 않은
     * 학생 id(경로 값 등)로 묶음을 만들어 다른 학원 진도를 읽지 못하게. 호출·메서드 참조 모두 잡는다. 받은 묶음을 좁히는 only는 허용
     */
    static ArchRule academyStudentsAreCreatedOnlyInAuth(String basePackage) {
        String authPackage = basePackage + ".auth";
        return classes()
                .should(new ArchCondition<JavaClass>("학원 학생 묶음은 auth 패키지에서만 만든다") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        String packageName = javaClass.getPackageName();
                        if (packageName.equals(authPackage) || packageName.startsWith(authPackage + ".")) {
                            return;
                        }
                        Stream<JavaCodeUnitAccess<?>> accesses = Stream.concat(
                                javaClass.getMethodCallsFromSelf().stream(),
                                javaClass.getMethodReferencesFromSelf().stream());
                        accesses.filter(access -> access.getTargetOwner().isEquivalentTo(AcademyStudents.class)
                                        && access.getName().equals("of"))
                                .forEach(access ->
                                        events.add(SimpleConditionEvent.violated(access, access.getDescription())));
                    }
                })
                .allowEmptyShould(true);
    }

    /**
     * 진도표 api(ClassSchedules — 학원 범위만 보고 담당 반은 모른다)는 clazz 밖에서 {base}.teacher.TeacherScope만 참조한다. TeacherScope는 범위 확인을 거친
     * 반(ScopedClass)으로만 부르므로, 다른 곳이 학원·반 id를 직접 넘겨 담당이 아닌 반의 진도표를 바꾸지 못하게 한다(ADR 0030, 이슈 #41)
     */
    static ArchRule classSchedulesOnlyThroughTeacherScope(String basePackage) {
        return noClasses()
                .that()
                .resideOutsideOfPackage(basePackage + ".clazz..")
                .and()
                .doNotHaveFullyQualifiedName(basePackage + ".teacher.TeacherScope")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(ClassSchedules.class)
                .because("진도표 쓰기는 담당 반 확인을 거친 TeacherScope로만 한다")
                .allowEmptyShould(true);
    }

    /**
     * 반 순서 저장({base}.clazz.api.ClassManagement.reorder — 학원 범위만 보고 누가 부르는지·잠금은 모른다)은 clazz 밖에서
     * {base}.admin.ClassOrderService만 부른다. 그 서비스가 학원 잠금과 활성 관리자 확인을 먼저 하므로, 다른 곳이 부르면 교사가 학원 전체 순서를 바꾸거나 반
     * 생성의 맨 뒤 자리 계산과 번호가 겹친다(ADR 0061)
     */
    static ArchRule classReorderOnlyThroughClassOrderService(String basePackage) {
        return noClasses()
                .that()
                .resideOutsideOfPackage(basePackage + ".clazz..")
                .and()
                .doNotHaveFullyQualifiedName(basePackage + ".admin.ClassOrderService")
                .should()
                .accessTargetWhere(methodOf(basePackage + ".clazz.api.ClassManagement", "반 순서 저장", "reorder"))
                .because("반 순서 저장은 학원 잠금과 관리자 확인을 거친 ClassOrderService로만 한다(ADR 0061)")
                .allowEmptyShould(true);
    }

    /**
     * 개인 코드 수단 만들기·재발급({base}.auth.AuthIdentity의 personalCode·reissuePersonalCode)은 {base}.auth.PersonalCodeStore만 부른다. Store가
     * 해시와 암호문을 한 번에 쓰므로, 다른 곳이 엔티티를 직접 바꾸면 해시와 암호문이 어긋날 길이 생긴다(ADR 0054). 두 메서드는 패키지 전용이라 auth 밖은 컴파일이
     * 막고, 이 규칙은 auth 안을 막는다
     */
    static ArchRule personalCodeWritesOnlyThroughStore(String basePackage) {
        String identity = basePackage + ".auth.AuthIdentity";
        return noClasses()
                .that()
                .doNotHaveFullyQualifiedName(basePackage + ".auth.PersonalCodeStore")
                .and()
                .doNotHaveFullyQualifiedName(identity)
                .should()
                .accessTargetWhere(methodOf(identity, "AuthIdentity의 개인 코드 쓰기", "personalCode", "reissuePersonalCode"))
                .because("개인 코드는 PersonalCodeStore가 해시와 암호문을 함께 쓴다(ADR 0054)")
                .allowEmptyShould(true);
    }

    /**
     * 백필용 조건부 UPDATE(AuthIdentityRepository.fillCodeCipher·rewrapCodeCipher)는 {base}.auth.PersonalCodeBackfill만 부른다. 이 둘은 엔티티를
     * 거치지 않고 암호문 칸을 바꾸므로 다른 곳이 부르면 해시와 맞지 않는 암호문이 들어갈 수 있다(ADR 0054)
     */
    static ArchRule personalCodeCipherUpdatesOnlyThroughBackfill(String basePackage) {
        String repository = basePackage + ".auth.AuthIdentityRepository";
        return noClasses()
                .that()
                .doNotHaveFullyQualifiedName(basePackage + ".auth.PersonalCodeBackfill")
                .and()
                .doNotHaveFullyQualifiedName(repository)
                .should()
                .accessTargetWhere(methodOf(repository, "개인 코드 암호문 조건부 UPDATE", "fillCodeCipher", "rewrapCodeCipher"))
                .because("암호문 칸만 바꾸는 UPDATE는 백필 실행기의 일이다(ADR 0054)")
                .allowEmptyShould(true);
    }

    /** owner의 이름이 names 중 하나인 메서드에 닿는 접근: 호출과 메서드 참조 모두(callMethodWhere는 참조를 못 본다) */
    private static com.tngtech.archunit.base.DescribedPredicate<com.tngtech.archunit.core.domain.JavaAccess<?>>
            methodOf(String owner, String description, String... names) {
        java.util.Set<String> targets = java.util.Set.of(names);
        return new com.tngtech.archunit.base.DescribedPredicate<>(description) {
            @Override
            public boolean test(com.tngtech.archunit.core.domain.JavaAccess<?> access) {
                return access.getTargetOwner().getFullName().equals(owner) && targets.contains(access.getName());
            }
        };
    }

    /**
     * 반 미리보기 소속 api(ClassPreviews — 학원 범위만 보고 담당 반·반 상태·학생 역할은 모른다)는 clazz 밖에서 {base}.teacher.PreviewStudentService만
     * 참조한다. 다른 곳이 실제 학생 id를 붙이면 그 학생에게 회차가 전부 열린다(ADR 0047)
     */
    static ArchRule classPreviewsOnlyThroughPreviewStudentService(String basePackage) {
        return onlyPreviewStudentService(basePackage, ".clazz..", ClassPreviews.class);
    }

    /** 미리보기 학생 계정 api(PreviewAccounts)는 auth 밖에서 {base}.teacher.PreviewStudentService만 참조한다(ADR 0047) */
    static ArchRule previewAccountsOnlyThroughPreviewStudentService(String basePackage) {
        return onlyPreviewStudentService(basePackage, ".auth..", PreviewAccounts.class);
    }

    /** 미리보기 세션 api(PreviewSessions — 교사 세션을 끊고 학생 쿠키를 만든다)는 auth 밖에서 {base}.teacher.PreviewStudentService만 참조한다(ADR 0047·0048) */
    static ArchRule previewSessionsOnlyThroughPreviewStudentService(String basePackage) {
        return onlyPreviewStudentService(basePackage, ".auth..", PreviewSessions.class);
    }

    /**
     * 관리자 반·학생 서비스({base}.admin.ClassAdminService·StudentAdminService — 교사에게도 열림, ADR 0056)는 관리자 확인(StaffAccounts.
     * requireActiveAdmin)을 부르지 않고, 공개 메서드마다 관리 범위를 계산(ManageScopes.of)하고 범위 확인 메서드(ManageScope의 require·filter 계열) 중
     * 하나를 부른다. 학원 잠금(AcademyDirectory.lockForAdminWrite)을 부르는 메서드는 잠금을 범위 계산보다 앞 줄에서 부른다(잠금 전에 계산하면 그사이 빠진
     * 담당으로 통과 — TeacherScopeLockOrderCommitTest가 한 경로로 실제 재현). 범위는 서비스 안에서 계산하므로 인자로 강제할 수 없어 이 규칙으로 막는다. 확인 없이
     * 열린 메서드는 unchecked에 시그니처로 적는다(새 반 만들기·학원 전체 고르기 목록 — 같은 이름의 다른 메서드는 면제 안 됨). 대상이 0개면 실패(서비스 이름이
     * 바뀌면 규칙이 꺼지지 않게). 값의 흐름(확인한 id와 쓰는 id가 같은지)은 못 보므로 경로별 "담당 아닌 반 404" 테스트와 함께 쓴다
     */
    static ArchRule adminManageServicesComputeAndCheckScope(String basePackage) {
        String admin = basePackage + ".admin.";
        Set<String> services = Set.of(admin + "ClassAdminService", admin + "StudentAdminService");
        Set<String> unchecked = Set.of(
                admin + "ClassAdminService.create(long, long, " + admin + "web.dto.ClassCreateRequest)",
                admin + "ClassAdminService.options(long, long)");
        String academyLock = basePackage + ".academy.api.AcademyDirectory";
        String scopes = admin + "ManageScopes";
        String scope = admin + "ManageScope";
        Set<String> checks =
                Set.of("requireClass", "requireCodeClass", "requireStudent", "filterClasses", "classIdsInScope");
        String staffAccounts = basePackage + ".auth.api.StaffAccounts";
        return methods()
                .that()
                .arePublic()
                .and()
                .areDeclaredInClassesThat(new com.tngtech.archunit.base.DescribedPredicate<JavaClass>("관리자 반·학생 서비스") {
                    @Override
                    public boolean test(JavaClass c) {
                        return services.contains(c.getName());
                    }
                })
                .should(new ArchCondition<JavaMethod>("관리 범위를 계산하고 확인한다") {
                    @Override
                    public void check(JavaMethod method, ConditionEvents events) {
                        boolean adminCheck = false;
                        boolean checked = false;
                        int firstScopeLine = Integer.MAX_VALUE;
                        int firstLockLine = Integer.MAX_VALUE;
                        for (var call : method.getMethodCallsFromSelf()) {
                            String owner = call.getTargetOwner().getName();
                            String name = call.getName();
                            adminCheck |= owner.equals(staffAccounts) && name.equals("requireActiveAdmin");
                            if (owner.equals(scopes) && name.equals("of")) {
                                firstScopeLine = Math.min(firstScopeLine, call.getLineNumber());
                            }
                            if (owner.equals(academyLock) && name.equals("lockForAdminWrite")) {
                                firstLockLine = Math.min(firstLockLine, call.getLineNumber());
                            }
                            checked |= owner.startsWith(scope) && !owner.equals(scopes) && checks.contains(name);
                        }
                        boolean computed = firstScopeLine != Integer.MAX_VALUE;
                        String where = method.getOwner().getName() + "." + method.getName();
                        if (computed && firstLockLine != Integer.MAX_VALUE && firstLockLine > firstScopeLine) {
                            events.add(SimpleConditionEvent.violated(
                                    method, where + "가 학원 잠금 전에 범위를 계산한다(잠금 뒤에 ManageScopes.of)"));
                        }
                        if (adminCheck) {
                            events.add(SimpleConditionEvent.violated(
                                    method, where + "가 requireActiveAdmin을 부른다(교사에게 401 — 관리 범위로)"));
                        }
                        if (!computed) {
                            events.add(
                                    SimpleConditionEvent.violated(method, where + "가 ManageScopes.of로 범위를 계산하지 않는다"));
                        }
                        if (!checked && !unchecked.contains(method.getFullName())) {
                            events.add(SimpleConditionEvent.violated(
                                    method,
                                    where + "가 범위 확인(" + String.join("·", new TreeSet<>(checks)) + ")을 부르지 않는다 ["
                                            + method.getFullName() + "]"));
                        }
                    }
                })
                .because("교사에게 열린 관리자 서비스는 담당 반 범위로 거른다(ADR 0056)");
    }

    /**
     * 관리 범위 값(ManageScope.WholeAcademy·OwnClasses)은 ManageScopes만 만든다(DB의 지금 역할로 고름). ManageScopes 밖에서 WholeAcademy를 직접 만들면 교사
     * 요청이 학원 전체로 통과한다(ADR 0056)
     */
    static ArchRule manageScopesAreCreatedOnlyByManageScopes(String basePackage) {
        String scope = basePackage + ".admin.ManageScope$";
        return noClasses()
                .that()
                .doNotHaveFullyQualifiedName(basePackage + ".admin.ManageScopes")
                .should()
                .callConstructorWhere(new com.tngtech.archunit.base.DescribedPredicate<>("관리 범위 값의 생성자") {
                    @Override
                    public boolean test(com.tngtech.archunit.core.domain.JavaConstructorCall call) {
                        String owner = call.getTargetOwner().getName();
                        return owner.equals(scope + "WholeAcademy") || owner.equals(scope + "OwnClasses");
                    }
                })
                .because("관리 범위는 DB의 지금 역할로 ManageScopes.of가 고른다(ADR 0056)");
    }

    private static ArchRule onlyPreviewStudentService(String basePackage, String homePackage, Class<?> api) {
        return noClasses()
                .that()
                .resideOutsideOfPackage(basePackage + homePackage)
                .and()
                .doNotHaveFullyQualifiedName(basePackage + ".teacher.PreviewStudentService")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(api)
                .because("미리보기 쓰기는 범위 확인(담당·진행 중 반)을 거친 PreviewStudentService로만 한다")
                .allowEmptyShould(true);
    }

    /** 패키지가 속한 모듈 이름. 모듈 패키지가 아니면 null. */
    static String moduleOf(String packageName, String basePackage) {
        if (!packageName.startsWith(basePackage + ".")) {
            return null;
        }
        String rest = packageName.substring(basePackage.length() + 1);
        int dot = rest.indexOf('.');
        String first = dot < 0 ? rest : rest.substring(0, dot);
        return MODULES.contains(first) ? first : null;
    }

    private static List<String> academyIdProblems(JavaMethod method) {
        List<String> problems = new ArrayList<>();
        Parameter[] parameters = method.reflect().getParameters();
        if (Arrays.stream(parameters).anyMatch(p -> !p.isNamePresent())) {
            problems.add("파라미터 이름이 클래스 파일에 없다(-parameters 확인)");
            return problems;
        }
        if (parameters.length == 0 || !parameters[0].getName().equals(ACADEMY_ID)) {
            problems.add("academyId가 첫 파라미터가 아니다");
        }
        if (method.isAnnotatedWith(Query.class)) {
            String query = method.reflect().getAnnotation(Query.class).value();
            if (!ACADEMY_ID_PARAMETER_IN_QUERY.matcher(query).find()) {
                problems.add("@Query가 :academyId를 쓰지 않는다");
            }
            return problems;
        }
        String name = method.getName();
        int by = name.indexOf("By");
        if (by < 0) {
            problems.add("파생 쿼리 이름에 By가 없다");
            return problems;
        }
        String criteria = name.substring(by + 2);
        int orderBy = criteria.indexOf("OrderBy");
        if (orderBy >= 0) {
            criteria = criteria.substring(0, orderBy);
        }
        if (!DERIVED_CRITERIA_STARTS_WITH_ACADEMY_ID.matcher(criteria).matches()) {
            problems.add("파생 쿼리 조건이 AcademyId로 시작하지 않는다(값은 순서로 묶인다)");
        }
        if (DERIVED_OR.matcher(criteria).find()) {
            problems.add("파생 쿼리에 Or 조건이 있다(학원 조건을 벗어난다)");
        }
        return problems;
    }

    private static Optional<String> findEntity(JavaType type) {
        if (type instanceof JavaParameterizedType parameterized) {
            for (JavaType argument : parameterized.getActualTypeArguments()) {
                Optional<String> found = findEntity(argument);
                if (found.isPresent()) {
                    return found;
                }
            }
        } else if (type instanceof JavaWildcardType wildcard) {
            for (JavaType bound : wildcard.getUpperBounds()) {
                Optional<String> found = findEntity(bound);
                if (found.isPresent()) {
                    return found;
                }
            }
        } else if (type instanceof JavaGenericArrayType array) {
            return findEntity(array.getComponentType());
        }
        JavaClass erasure = type.toErasure().getBaseComponentType();
        return erasure.isAnnotatedWith(Entity.class) ? Optional.of(erasure.getName()) : Optional.empty();
    }
}
