package com.smartcattle.core_service.common.aspect;

import com.smartcattle.core_service.config.properties.RateLimitProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrustedClientIpResolverTest {

    @Test
    void usesRemoteAddressWhenRequestDoesNotComeFromConfiguredProxy() {
        HttpServletRequest request = request("198.51.100.10", "203.0.113.10");
        TrustedClientIpResolver resolver = new TrustedClientIpResolver(new RateLimitProperties("10.0.0.0/8"));

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.10");
    }

    @Test
    void usesRealIpOnlyWhenRemoteAddressMatchesConfiguredProxy() {
        HttpServletRequest request = request("10.12.0.8", "203.0.113.10");
        TrustedClientIpResolver resolver = new TrustedClientIpResolver(new RateLimitProperties("10.0.0.0/8"));

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.10");
    }

    @Test
    void ignoresMalformedForwardedAddress() {
        HttpServletRequest request = request("10.12.0.8", "not-an-ip");
        TrustedClientIpResolver resolver = new TrustedClientIpResolver(new RateLimitProperties("10.0.0.0/8"));

        assertThat(resolver.resolve(request)).isEqualTo("10.12.0.8");
    }

    private HttpServletRequest request(String remoteAddress, String realIp) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(remoteAddress);
        when(request.getHeader("X-Real-IP")).thenReturn(realIp);
        return request;
    }
}
