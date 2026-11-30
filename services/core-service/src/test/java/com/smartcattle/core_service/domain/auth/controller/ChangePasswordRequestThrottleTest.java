package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.aspect.RateLimitAspect;
import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.common.exception.GlobalExceptionHandler;
import com.smartcattle.core_service.config.properties.RateLimitProperties;
import com.smartcattle.core_service.domain.auth.api.AuthCookieTransport;
import com.smartcattle.core_service.domain.auth.dto.ChangePasswordRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasskeyReauthenticationService;
import com.smartcattle.core_service.domain.auth.service.PasskeyService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercises the actual controller AOP boundary, not annotation text or a manually invoked aspect. */
class ChangePasswordRequestThrottleTest {
    private final AuthService auth = mock(AuthService.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final Map<String, Long> windows = new HashMap<>();
    private final User actor = User.builder().id(UUID.randomUUID()).build();
    private MockMvc mvc;

    @BeforeEach void setUp() {
        when(redis.execute(any(), anyList(), any(Object[].class))).thenAnswer(call -> {
            List<String> keys = call.getArgument(1);
            return windows.merge(keys.getFirst(), 1L, Long::sum);
        });
        var controller = new AuthController(auth, mock(PasskeyService.class),
                mock(PasskeyReauthenticationService.class), mock(AuthCookieTransport.class));
        var proxy = new AspectJProxyFactory(controller);
        proxy.setProxyTargetClass(true);
        proxy.addAspect(new RateLimitAspect(redis,
                new TrustedClientIpResolver(new RateLimitProperties("192.0.2.0/24")), new MockEnvironment()));
        AuthController throttled = proxy.getProxy();
        mvc = MockMvcBuilders.standaloneSetup(throttled)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        authenticate(actor);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void changingSourceIpCannotBypassAuthenticatedActorBudget() throws Exception {
        for (int i = 1; i <= 5; i++) mvc.perform(request("198.51.100." + i)).andExpect(status().isOk());
        mvc.perform(request("198.51.100.6")).andExpect(status().isTooManyRequests());
        verify(auth, times(5)).changePassword(any(User.class), any(ChangePasswordRequest.class));
    }

    @Test void changingActorCannotBypassSourceIpBudgetOrSpoofForwardedHeaders() throws Exception {
        for (int i = 0; i < 5; i++) {
            authenticate(User.builder().id(UUID.randomUUID()).build());
            mvc.perform(request("198.51.100.11").header("X-Real-IP", "203.0.113." + i))
                    .andExpect(status().isOk());
        }
        authenticate(User.builder().id(UUID.randomUUID()).build());
        mvc.perform(request("198.51.100.11").header("X-Real-IP", "203.0.113.99"))
                .andExpect(status().isTooManyRequests());
        verify(auth, times(5)).changePassword(any(User.class), any(ChangePasswordRequest.class));
    }

    @Test void trustedIngressSeparatesDifferentClientsWithoutCreatingAFarmScopedBucket() throws Exception {
        for (int i = 0; i < 5; i++) mvc.perform(request("192.0.2.9").header("X-Real-IP", "203.0.113.1"))
                .andExpect(status().isOk());
        authenticate(User.builder().id(UUID.randomUUID()).build());
        mvc.perform(request("192.0.2.9").header("X-Real-IP", "203.0.113.2")).andExpect(status().isOk());
        assertThat(windows.keySet()).anyMatch(key -> key.contains("203.0.113.1"))
                .anyMatch(key -> key.contains("203.0.113.2"));
    }

    private MockHttpServletRequestBuilder request(String ip) {
        return post("/auth/change-password").with(request -> { request.setRemoteAddr(ip); return request; })
                .contentType("application/json")
                .content("{\"oldPassword\":\"Original-password-1\",\"newPassword\":\"Replacement-password-2\"}");
    }
    private void authenticate(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }
}
