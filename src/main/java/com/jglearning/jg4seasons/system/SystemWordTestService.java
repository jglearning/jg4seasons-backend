package com.jglearning.jg4seasons.system;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.AcademyRegistry;
import com.jglearning.jg4seasons.academy.api.AcademyWordTestSettings;
import com.jglearning.jg4seasons.academy.api.WordTestClassScope;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import com.jglearning.jg4seasons.auth.api.Operators;
import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.clazz.api.ClassManagement;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.infra.audit.AuditAction;
import com.jglearning.jg4seasons.infra.audit.AuditLogger;
import com.jglearning.jg4seasons.infra.audit.AuditTarget;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.system.web.dto.WordTestSettingsRequest;
import com.jglearning.jg4seasons.system.web.dto.WordTestSettingsResponse;
import com.jglearning.jg4seasons.system.web.dto.WordTestSettingsResponse.WordTestSettingsClass;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영자 학원 단어시험 설정(#142, ADR 0052). 값은 academy settings(읽기 AcademyDirectory, 쓰기 AcademyWordTestSettings), 반은 clazz에서 받아 조립한다.
 * 모든 메서드는 먼저 요청한 사람이 지금도 활성 운영자인지 확인한다. 판정(학생·교사 경로의 404 FEATURE_DISABLED)은 여기서 하지 않는다 — WordTestAccess 한 곳
 */
@Service
@Transactional
public class SystemWordTestService {

    private final Operators operators;
    private final AcademyRegistry registry;
    private final AcademyDirectory academies;
    private final AcademyWordTestSettings settings;
    private final ClassManagement classes;
    private final AuditLogger auditLogger;

    SystemWordTestService(
            Operators operators,
            AcademyRegistry registry,
            AcademyDirectory academies,
            AcademyWordTestSettings settings,
            ClassManagement classes,
            AuditLogger auditLogger) {
        this.operators = operators;
        this.registry = registry;
        this.academies = academies;
        this.settings = settings;
        this.classes = classes;
        this.auditLogger = auditLogger;
    }

    @Transactional(readOnly = true)
    public WordTestSettingsResponse get(long actorId, long academyId) {
        operators.requireActiveOperator(actorId);
        registry.find(academyId);
        return response(academyId, classes.list(academyId, Optional.empty()));
    }

    /**
     * 학원 관리 쓰기는 학원 행 잠금으로 줄 세운다(다른 관리 쓰기와 같은 규칙, 가장 먼저) — 지금 값을 읽고 고쳐 쓰고 감사 before도 잠금 뒤에 읽어야 동시 PUT 한쪽이 사라지지
     * 않는다. 켜면서 빈 목록 400, 그 학원 반이 아닌 id 404, 새로 넣는 반이 진행 중이 아니면 400 — 모두 아무것도 바꾸지 않는다
     */
    public WordTestSettingsResponse set(long actorId, long academyId, WordTestSettingsRequest request) {
        academies.lockForAdminWrite(academyId);
        operators.requireActiveOperator(actorId);
        registry.find(academyId);
        Set<Long> requested = new TreeSet<>(request.classIds());
        if (request.enabled() && requested.isEmpty()) {
            throw ApiException.validation("classIds", "단어시험을 쓸 반을 하나 이상 골라 주세요");
        }
        List<ClassDetail> all = classes.list(academyId, Optional.empty());
        Map<Long, ClassDetail> byId = all.stream().collect(Collectors.toMap(ClassDetail::id, Function.identity()));
        if (!byId.keySet().containsAll(requested)) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
        }
        Map<String, Object> before = current(academyId);
        @Nullable List<Long> chosen = classIdsOf(academyId);
        Set<Long> kept = chosen == null ? Set.of() : Set.copyOf(chosen);
        boolean addsInactive = requested.stream()
                .filter(id -> !kept.contains(id))
                .anyMatch(id -> byId.get(id).status() != ClassStatus.ACTIVE);
        if (addsInactive) {
            throw ApiException.validation("classIds", "진행 중인 반만 새로 고를 수 있어요");
        }
        settings.replace(
                academyId,
                request.enabled(),
                WordTestGrading.fromValue(request.grading()),
                new WordTestClassScope.Only(requested));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before);
        detail.put("after", current(academyId));
        auditLogger.record(
                academyId, actorId, AuditAction.WORD_TEST_SETTINGS_SET, AuditTarget.ACADEMY, academyId, detail);
        return response(academyId, all);
    }

    private WordTestSettingsResponse response(long academyId, List<ClassDetail> all) {
        @Nullable List<Long> chosen = classIdsOf(academyId);
        Set<Long> shown = chosen == null ? Set.of() : Set.copyOf(chosen);
        List<WordTestSettingsClass> items = all.stream()
                .filter(c -> c.status() == ClassStatus.ACTIVE || shown.contains(c.id()))
                .map(c -> new WordTestSettingsClass(c.id(), c.name(), c.status().value(), c.studentCount()))
                .toList();
        return new WordTestSettingsResponse(
                academies.wordTestEnabled(academyId),
                academies.wordTestGrading(academyId).value(),
                chosen,
                items);
    }

    /** 감사 before·after: GET과 같은 해석 값. classIds 없음(학원 전체)은 null이라 Map.of가 아니라 LinkedHashMap */
    private Map<String, Object> current(long academyId) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("enabled", academies.wordTestEnabled(academyId));
        value.put("grading", academies.wordTestGrading(academyId).value());
        value.put("classIds", classIdsOf(academyId));
        return value;
    }

    /** 학원 전체면 null, 아니면 id 오름차순(Only는 집합이라 저장 순서가 없다) */
    private @Nullable List<Long> classIdsOf(long academyId) {
        return switch (academies.wordTestClassScope(academyId)) {
            case WordTestClassScope.All all -> null;
            case WordTestClassScope.Only only ->
                only.classIds().stream().sorted().toList();
        };
    }
}
