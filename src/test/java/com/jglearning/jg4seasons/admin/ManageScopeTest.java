package com.jglearning.jg4seasons.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.admin.ManageScope.OwnClasses;
import com.jglearning.jg4seasons.admin.ManageScope.WholeAcademy;
import com.jglearning.jg4seasons.clazz.api.ClassDetail;
import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ManageScopeTest {

    static final long ACADEMY = 1;
    static final long ACTOR = 7;

    @Test
    void 새_반_담당은_관리자면_그대로_교사면_자기를_더해_둘_다_오름차순_변경_불가() {
        Set<Long> input = new java.util.LinkedHashSet<>(List.of(9L, 3L));
        Set<Long> admin = new WholeAcademy(ACADEMY, ACTOR).withCreator(input);
        Set<Long> teacher = new OwnClasses(ACADEMY, ACTOR, Set.of(), Set.of(), id -> false).withCreator(input);

        assertThat(admin).containsExactly(3L, 9L);
        assertThat(teacher).containsExactly(3L, ACTOR, 9L);
        assertThatThrownBy(() -> admin.add(1L)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> teacher.add(1L)).isInstanceOf(UnsupportedOperationException.class);
        input.add(1L);
        assertThat(admin).doesNotContain(1L);
    }

    @Test
    void 학원_전체는_모든_반과_학생을_통과시키고_역할은_admin() {
        ManageScope scope = new WholeAcademy(ACADEMY, ACTOR);

        assertThatCode(() -> {
                    scope.requireClass(99);
                    scope.requireCodeClass(99);
                    scope.requireStudent(500);
                })
                .doesNotThrowAnyException();
        assertThat(scope.role()).isEqualTo("admin");
        assertThat(scope.actorId()).isEqualTo(ACTOR);
        assertThat(scope.filterClasses(List.of(detail(1), detail(3))))
                .extracting(ClassDetail::id)
                .containsExactly(1L, 3L);
    }

    @Test
    void 담당_반은_담당_반만_통과시키고_역할은_teacher() {
        ManageScope scope = new OwnClasses(ACADEMY, ACTOR, Set.of(1L, 2L), Set.of(1L), studentId -> studentId == 500);

        assertThatCode(() -> scope.requireClass(2)).doesNotThrowAnyException();
        assertNotFound(() -> scope.requireClass(3));
        assertThat(scope.role()).isEqualTo("teacher");
        assertThat(scope.filterClasses(List.of(detail(1), detail(2), detail(3))))
                .extracting(ClassDetail::id)
                .containsExactly(1L, 2L);
    }

    @Test
    void 개인_코드_평문은_진행_중인_담당_반만() {
        ManageScope scope = new OwnClasses(ACADEMY, ACTOR, Set.of(1L, 2L), Set.of(1L), studentId -> false);

        assertThatCode(() -> scope.requireCodeClass(1)).doesNotThrowAnyException();
        assertNotFound(() -> scope.requireCodeClass(2)); // 담당이지만 끝난 반
        assertNotFound(() -> scope.requireCodeClass(3)); // 담당 아님
    }

    @Test
    void 학생은_지금_소속이_담당_반인지로() {
        ManageScope scope = new OwnClasses(ACADEMY, ACTOR, Set.of(1L), Set.of(1L), studentId -> studentId == 500);

        assertThatCode(() -> scope.requireStudent(500)).doesNotThrowAnyException();
        assertNotFound(() -> scope.requireStudent(501));
    }

    @Test
    void 진행_중_반은_담당_반의_부분집합이어야_한다() {
        assertThatThrownBy(() -> new OwnClasses(ACADEMY, ACTOR, Set.of(1L), Set.of(1L, 2L), id -> false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
    }

    private static ClassDetail detail(long id) {
        return new ClassDetail(
                id,
                "반" + id,
                1,
                LocalDate.of(2026, 3, 2),
                1,
                List.of(1),
                "ABCD2345",
                Instant.parse("2026-03-01T00:00:00Z"),
                false,
                ClassStatus.ACTIVE,
                0);
    }
}
