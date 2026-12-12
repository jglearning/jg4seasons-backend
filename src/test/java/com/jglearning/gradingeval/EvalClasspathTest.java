package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;

/** 채점 평가 코드(별도 소스 묶음 eval)가 테스트 클래스패스에 들어오는지. 순수 로직 단위 테스트가 CI에서 돌려면 필요 */
class EvalClasspathTest {

    @Test
    void eval_패키지를_테스트에서_읽는다() {
        assertThatCode(() -> Class.forName("com.jglearning.gradingeval.EvalMarker"))
                .doesNotThrowAnyException();
    }
}
