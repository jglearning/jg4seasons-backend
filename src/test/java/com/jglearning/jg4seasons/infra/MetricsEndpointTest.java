package com.jglearning.jg4seasons.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** 지표 수집 프로그램이 읽는 앱 지표. 로그인 없이 열리고, 바깥에서는 Nginx가 막는다(NginxConfigTest). */
@IntegrationTest
class MetricsEndpointTest {

    @Autowired
    MockMvcTester mvc;

    @Test
    void 지표는_로그인_없이_읽을_수_있다() {
        var result = mvc.get().uri("/actuator/prometheus").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyText().contains("hikaricp_connections", "jvm_memory_used_bytes");
    }

    @Test
    void 지표는_GET만_열린다() {
        // CSRF에서 먼저 막히면(403) 접근 규칙을 확인하지 못하므로 맞는 값을 보낸다
        var result = mvc.post()
                .uri("/actuator/prometheus")
                .cookie(AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .exchange();

        assertThat(result).hasStatus(401);
    }
}
