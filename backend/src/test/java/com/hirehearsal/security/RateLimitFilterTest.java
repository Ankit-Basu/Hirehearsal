package com.hirehearsal.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.hirehearsal.config.HirehearsalProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

    private final RateLimitFilter filter = new RateLimitFilter(
            new HirehearsalProperties.RateLimit(true, 2, Duration.ofMinutes(10), 1, Duration.ofMinutes(1)));

    @Test
    void refusesOnceTheBucketIsEmptyAndSaysWhenToRetry() throws Exception {
        assertThat(post("/api/interviews", "10.0.0.1", null).getStatus()).isEqualTo(200);
        assertThat(post("/api/interviews/abc/answers", "10.0.0.1", null).getStatus()).isEqualTo(200);

        MockHttpServletResponse refused = post("/api/interviews", "10.0.0.1", null);
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getContentType()).isEqualTo("application/problem+json");
        assertThat(Long.parseLong(refused.getHeader("Retry-After"))).isPositive();

        // Another client has its own bucket.
        assertThat(post("/api/interviews", "10.0.0.2", null).getStatus()).isEqualTo(200);
    }

    @Test
    void aForgedForwardedForHeaderDoesNotBuyAFreshBucket() throws Exception {
        post("/api/assessments", "10.0.0.3", "1.1.1.1");
        post("/api/assessments", "10.0.0.3", "2.2.2.2");
        assertThat(post("/api/assessments", "10.0.0.3", "3.3.3.3").getStatus()).isEqualTo(429);
    }

    @Test
    void signInHasItsOwnStricterLimit() throws Exception {
        assertThat(post("/api/auth/login", "10.0.0.4", null).getStatus()).isEqualTo(200);
        assertThat(post("/api/auth/login", "10.0.0.4", null).getStatus()).isEqualTo(429);
        assertThat(post("/api/interviews", "10.0.0.4", null).getStatus()).isEqualTo(200);
    }

    @Test
    void readsAndOtherPathsAreNeverLimited() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest read = new MockHttpServletRequest("GET", "/api/interviews/abc");
            read.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(read, response, new MockFilterChain());
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(post("/api/me/claim", "10.0.0.5", null).getStatus()).isEqualTo(200);
        }
    }

    @Test
    void canBeSwitchedOff() throws Exception {
        RateLimitFilter off = new RateLimitFilter(
                new HirehearsalProperties.RateLimit(false, 1, Duration.ofMinutes(10), 1, Duration.ofMinutes(1)));
        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/interviews");
            MockHttpServletResponse response = new MockHttpServletResponse();
            off.doFilter(request, response, new MockFilterChain());
            assertThat(response.getStatus()).isEqualTo(200);
        }
    }

    private MockHttpServletResponse post(String path, String remoteAddr, String forwardedFor) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
