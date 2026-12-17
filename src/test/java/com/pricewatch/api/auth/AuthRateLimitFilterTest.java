package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class AuthRateLimitFilterTest {
    @Test
    void reportsRetryAfterAndDoesNotApplyTheLimitToPublicReads() throws Exception {
        var filter = new AuthRateLimitFilter(JsonMapper.builder().build());
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(send(filter, "POST", "/auth/register").getStatus()).isEqualTo(200);
        }
        var rejected = send(filter, "POST", "/auth/register");
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentAsString()).contains("RATE_LIMITED");
        assertThat(Long.parseLong(rejected.getHeader("Retry-After"))).isBetween(1L, 60L);
        assertThat(send(filter, "GET", "/products").getStatus()).isEqualTo(200);
        assertThat(send(filter, "POST", "/auth/login").getStatus()).isEqualTo(200);
    }

    @Test
    void boundsPeersPerOperationAndStartsANewWindowWhenItExpires() {
        var filter = new AuthRateLimitFilter(JsonMapper.builder().build());
        var operation = AuthRateLimitFilter.Operation.LOGIN;
        long period = Duration.ofMinutes(1).toNanos();
        for (int peer = 0; peer < 120; peer++) {
            assertThat(filter.retryAfter(operation, "peer-" + peer, 0L)).isZero();
        }
        assertThat(filter.retryAfter(operation, "another-peer", period - 1)).isEqualTo(1);
        assertThat(filter.retryAfter(operation, "another-peer", period)).isZero();
    }

    private static MockHttpServletResponse send(AuthRateLimitFilter filter, String method, String path) throws Exception {
        var request = new MockHttpServletRequest(method, "/api/v1" + path);
        request.setContextPath("/api/v1");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
