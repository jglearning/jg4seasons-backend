package com.jglearning.jg4seasons.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** 운영 코드에 아키텍처 규칙을 적용한다. 규칙 자체가 위반을 잡는지는 ArchitectureRulesFixtureTest가 확인한다. */
@AnalyzeClasses(packages = ArchitectureTest.BASE, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    static final String BASE = "com.jglearning.jg4seasons";

    @ArchTest
    static final ArchRule 컨트롤러는_리포지토리를_직접_호출하지_않는다 = ArchitectureRules.controllersDoNotUseRepositories();

    @ArchTest
    static final ArchRule 컨트롤러는_엔티티를_반환하지_않는다 = ArchitectureRules.controllersDoNotReturnEntities();

    @ArchTest
    static final ArchRule 모든_컨트롤러_메서드에_접근_규칙이_있다 = ArchitectureRules.controllerMethodsHaveAccessRule();

    @ArchTest
    static final ArchRule 시간은_주입된_Clock으로만_얻는다 = ArchitectureRules.timeComesOnlyFromInjectedClock(BASE);

    @ArchTest
    static final ArchRule 학원_범위_리포지토리_메서드는_academyId를_받는다 =
            ArchitectureRules.academyScopedRepositoryMethodsTakeAcademyId();

    @ArchTest
    static final ArchRule 학원_범위_엔티티는_AcademyScopedRepository로만_다룬다 =
            ArchitectureRules.academyScopedEntitiesUseAcademyScopedRepository();

    @ArchTest
    static final ArchRule 모듈은_다른_모듈의_api_패키지만_참조한다 = ArchitectureRules.modulesUseOnlyOtherModulesApi(BASE);

    @ArchTest
    static final ArchRule 데이터_직접_접근은_persistence_패키지에서만 = ArchitectureRules.dataAccessOnlyInPersistencePackages();

    @ArchTest
    static final ArchRule content는_listening에_의존하지_않는다 = ArchitectureRules.contentDoesNotDependOnListening(BASE);

    @ArchTest
    static final ArchRule 학원_학생_묶음은_auth만_만든다 = ArchitectureRules.academyStudentsAreCreatedOnlyInAuth(BASE);

    @ArchTest
    static final ArchRule 진도표_쓰기는_TeacherScope만_부른다 = ArchitectureRules.classSchedulesOnlyThroughTeacherScope(BASE);

    @ArchTest
    static final ArchRule 반_순서_저장은_ClassOrderService만_부른다 =
            ArchitectureRules.classReorderOnlyThroughClassOrderService(BASE);

    @ArchTest
    static final ArchRule 개인_코드_쓰기는_PersonalCodeStore만_부른다 = ArchitectureRules.personalCodeWritesOnlyThroughStore(BASE);

    @ArchTest
    static final ArchRule 개인_코드_암호문_조건부_UPDATE는_PersonalCodeBackfill만_부른다 =
            ArchitectureRules.personalCodeCipherUpdatesOnlyThroughBackfill(BASE);

    @ArchTest
    static final ArchRule 미리보기_소속_쓰기는_PreviewStudentService만_부른다 =
            ArchitectureRules.classPreviewsOnlyThroughPreviewStudentService(BASE);

    @ArchTest
    static final ArchRule 미리보기_계정_쓰기는_PreviewStudentService만_부른다 =
            ArchitectureRules.previewAccountsOnlyThroughPreviewStudentService(BASE);

    @ArchTest
    static final ArchRule 미리보기_세션_쿠키는_PreviewStudentService만_부른다 =
            ArchitectureRules.previewSessionsOnlyThroughPreviewStudentService(BASE);

    @ArchTest
    static final ArchRule 관리자_반_학생_서비스는_범위를_계산하고_확인한다 = ArchitectureRules.adminManageServicesComputeAndCheckScope(BASE);

    @ArchTest
    static final ArchRule 관리_범위_값은_ManageScopes만_만든다 = ArchitectureRules.manageScopesAreCreatedOnlyByManageScopes(BASE);
}
