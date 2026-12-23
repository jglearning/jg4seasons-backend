package com.jglearning.jg4seasons.admin.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import java.lang.reflect.AnnotatedElement;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 관리자 경로 중 교사에게 열린 것의 허용 목록(ADR 0056). 경로를 열거나 닫으면 이 목록을 함께 고친다 — 실수로 TEACHER를 붙이거나(관리자 전용이 교사에게 열림)
 * 빠뜨리면(열기로 한 경로가 막힘) 여기서 실패한다. 적용 규칙은 메서드 규칙이 있으면 그것, 없으면 클래스 규칙(AccessRuleVerifier와 같은 방식)
 */
@IntegrationTest
class TeacherOpenAdminRoutesTest {

    static final Set<String> TEACHER_OPEN = Set.of(
            "GET /api/v1/admin/classes",
            "POST /api/v1/admin/classes",
            "GET /api/v1/admin/classes/options",
            "GET /api/v1/admin/classes/{id}",
            "PATCH /api/v1/admin/classes/{id}",
            "POST /api/v1/admin/classes/{id}/access-code/regenerate",
            "PUT /api/v1/admin/classes/{id}/weekdays",
            "GET /api/v1/admin/teachers/options",
            "GET /api/v1/admin/classes/{id}/students",
            "POST /api/v1/admin/classes/{id}/students",
            "GET /api/v1/admin/classes/{id}/students/personal-codes",
            "POST /api/v1/admin/classes/{id}/students/personal-codes/regenerate",
            "PATCH /api/v1/admin/students/{id}",
            "POST /api/v1/admin/students/{id}/move",
            "POST /api/v1/admin/students/search");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @Test
    void 교사에게_열린_관리자_경로는_허용_목록과_같다() {
        Set<String> open = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            if (!teacherPasses(handler)) {
                return;
            }
            for (String path : info.getPatternValues()) {
                if (!path.startsWith("/api/v1/admin/")) {
                    continue;
                }
                var methods = info.getMethodsCondition().getMethods();
                if (methods.isEmpty()) {
                    open.add("ANY " + path); // HTTP 메서드를 정하지 않은 매핑 — 허용 목록에 없으니 실패
                }
                methods.forEach(method -> open.add(method.name() + " " + path));
            }
        });

        assertThat(open).containsExactlyInAnyOrderElementsOf(TEACHER_OPEN);
    }

    /** 교사 통과 = 적용 규칙이 @PermitAll이거나 @RolesAllowed 값에 TEACHER */
    private static boolean teacherPasses(HandlerMethod handler) {
        boolean methodRule = AnnotatedElementUtils.hasAnnotation(handler.getMethod(), PermitAll.class)
                || AnnotatedElementUtils.hasAnnotation(handler.getMethod(), RolesAllowed.class)
                || AnnotatedElementUtils.hasAnnotation(handler.getMethod(), DenyAll.class);
        AnnotatedElement element = methodRule ? handler.getMethod() : handler.getBeanType();
        if (AnnotatedElementUtils.hasAnnotation(element, PermitAll.class)) {
            return true;
        }
        RolesAllowed roles = AnnotatedElementUtils.findMergedAnnotation(element, RolesAllowed.class);
        return roles != null && Arrays.asList(roles.value()).contains("TEACHER");
    }
}
