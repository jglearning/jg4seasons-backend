package com.jglearning.jg4seasons.academy.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 단어시험 허용 반(ADR 0052): 설정 없음 = 전체, 빈 목록 = 아무 반도 아님. 두 뜻이 타입으로 갈려 바꿔 읽을 수 없다(#133) */
class WordTestClassScopeAllowsTest {

    @Test
    void 전체는_어느_반이든_허용() {
        WordTestClassScope scope = new WordTestClassScope.All();

        assertThat(scope.allows(1L)).isTrue();
        assertThat(scope.allows(999L)).isTrue();
    }

    @Test
    void 빈_목록은_어느_반도_허용하지_않는다() {
        // 학원 전체로 읽으면 동의를 받지 않은 반까지 열린다
        WordTestClassScope scope = new WordTestClassScope.Only(Set.of());

        assertThat(scope.allows(1L)).isFalse();
    }

    @Test
    void 목록은_적힌_반만_허용() {
        WordTestClassScope scope = new WordTestClassScope.Only(Set.of(3L, 5L));

        assertThat(scope.allows(3L)).isTrue();
        assertThat(scope.allows(5L)).isTrue();
        assertThat(scope.allows(4L)).isFalse();
    }

    @Test
    void 목록은_만든_뒤_바뀌지_않는다() {
        Set<Long> source = new HashSet<>(Set.of(3L));
        WordTestClassScope scope = new WordTestClassScope.Only(source);

        source.add(4L);

        assertThat(scope.allows(4L)).isFalse();
    }

    @Test
    void 목록에_null은_거부() {
        assertThatThrownBy(() -> new WordTestClassScope.Only(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WordTestClassScope.Only(new HashSet<>(Arrays.asList(3L, null))))
                .isInstanceOf(NullPointerException.class);
    }
}
