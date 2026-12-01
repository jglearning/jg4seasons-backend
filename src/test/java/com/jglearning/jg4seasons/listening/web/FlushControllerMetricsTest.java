package com.jglearning.jg4seasons.listening.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.listening.FlushService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

/** 구간 카운터는 FlushService가 정상으로 끝난 뒤(커밋 뒤)에만 는다. DB 장애처럼 서비스가 실패하는 경우는 통합 테스트로 만들기 어려워 여기서 본다. */
class FlushControllerMetricsTest {

    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    final FlushService service = mock(FlushService.class);
    final FlushController controller =
            new FlushController(service, JsonMapper.builder().build(), new FlushMetrics(registry));

    private void assertBothZero() {
        for (String name :
                new String[] {"jg4seasons.listening.segments.received", "jg4seasons.listening.segments.dropped"}) {
            Counter counter = registry.find(name).counter();
            assertThat(counter).as(name).isNotNull();
            assertThat(counter.count()).as(name).isZero();
            assertThat(counter.getId().getTags()).as(name + " 라벨").isEmpty();
        }
    }

    @Test
    void 카운터는_처음부터_0이고_라벨이_없다() {
        assertBothZero();
    }

    @Test
    void 서비스가_실패하면_세지_않는다() {
        when(service.flush(anyLong(), anyLong(), any())).thenThrow(new DataAccessResourceFailureException("DB 중단"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(AuthCookieSupport.csrf());
        request.addHeader(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("1")
                .claim("aca", 1L)
                .build();

        assertThatThrownBy(() -> controller.flush(
                        jwt, FlushTest.body(FlushTest.newSession(), 1L, FlushTest.seg(0, 1000)), request))
                .isInstanceOf(DataAccessResourceFailureException.class);

        verify(service).flush(anyLong(), anyLong(), any());
        assertBothZero();
    }
}
