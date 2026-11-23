package com.smartcattle.core_service.common.aspect;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.List;
import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Narrow fault injection for Redis null/actor-only failure and legacy unauthenticated callers. */
class RateLimitAspectTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final TrustedClientIpResolver ips = mock(TrustedClientIpResolver.class);
    private final ProceedingJoinPoint point = mock(ProceedingJoinPoint.class);
    private final MockEnvironment environment = new MockEnvironment();
    private final RateLimitAspect aspect = new RateLimitAspect(redis, ips, environment);
    private final UUID actor = UUID.randomUUID();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach void httpContext() throws Throwable {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
        when(ips.resolve(any())).thenReturn("198.51.100.5");
        Signature signature = mock(Signature.class);
        when(signature.toLongString()).thenReturn("controller.send()");
        when(point.getSignature()).thenReturn(signature);
        when(point.proceed()).thenReturn("allowed");
        when(redis.execute(any(), anyList(), any(Object[].class))).thenReturn(1L);
    }
    @AfterEach void clear() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }
    private void authenticate(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
    private void trustedActor() { authenticate(User.builder().id(actor).build()); }
    private RateLimit policy(String method) throws Exception {
        return Policies.class.getDeclaredMethod(method).getAnnotation(RateLimit.class);
    }

    @Test void legacyIpOnlyCallerNeedsNoPrincipalAndKeepsItsOriginalKey() throws Throwable {
        assertThat(aspect.enforceRateLimit(point, policy("legacy"))).isEqualTo("allowed");
        verify(redis).execute(any(), eq(List.of("legacy:198.51.100.5:controller.send()")),
                eq("60000"), eq("5"), any());
    }
    @Test void malformedOrAnonymousPrincipalCannotAllocateAnActorWindow() throws Exception {
        for (Object principal : List.of("anonymousUser", User.builder().build())) {
            authenticate(principal);
            assertThatThrownBy(() -> aspect.enforceRateLimit(point, policy("actor")))
                    .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        }
        verifyNoInteractions(redis);
    }
    @Test void nullRedisAcknowledgementDoesNotProceed() throws Throwable {
        trustedActor();
        when(redis.execute(any(), anyList(), any(Object[].class))).thenReturn(null);
        unavailable("actor");
        verify(point, never()).proceed();
    }
    @Test void actorWindowFailureAfterSuccessfulIpCheckStillFailsClosed() throws Throwable {
        trustedActor();
        when(redis.execute(any(), anyList(), any(Object[].class)))
                .thenReturn(1L).thenThrow(new RedisConnectionFailureException("secret-host"));
        unavailable("actor");
        verify(point, never()).proceed();
    }
    @Test void configuredPropertyAppliesToBothWindowsAndDoesNotIncludeSelectedFarm() throws Throwable {
        trustedActor(); environment.withProperty("test.technical.budget", "3");
        assertThat(aspect.enforceRateLimit(point, policy("configured"))).isEqualTo("allowed");
        verify(redis).execute(any(), eq(List.of("configured:198.51.100.5:controller.send()")),
                eq("60000"), eq("3"), any());
        verify(redis).execute(any(), eq(List.of("configured:actor:" + actor + ":controller.send()")),
                eq("60000"), eq("3"), any());
    }
    @Test void aRefusedCallSaysWhenItsWindowFreesASlot() throws Throwable {
        // The window is full (6 > 5); its oldest call leaves it in 12.345 s, so the caller may retry in 13 s.
        when(redis.execute(any(), anyList(), any(Object[].class))).thenReturn(6L, 12_345L);
        assertThatThrownBy(() -> aspect.enforceRateLimit(point, policy("legacy")))
                .isInstanceOfSatisfying(AppException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        assertThat(response.getHeader("Retry-After")).isEqualTo("13");
        verify(point, never()).proceed();
    }

    @Test void aRefusedCallWhoseWaitCannotBeReadWaitsTheWholeWindow() throws Throwable {
        when(redis.execute(any(), anyList(), any(Object[].class)))
                .thenReturn(6L).thenThrow(new RedisConnectionFailureException("secret-host"));
        assertThatThrownBy(() -> aspect.enforceRateLimit(point, policy("legacy")))
                .isInstanceOfSatisfying(AppException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        verify(point, never()).proceed();
    }

    @Test void anAdmittedCallCarriesNoRetryHint() throws Throwable {
        assertThat(aspect.enforceRateLimit(point, policy("legacy"))).isEqualTo("allowed");
        assertThat(response.getHeader("Retry-After")).isNull();
    }

    @Test void invalidPropertyDoesNotDisableTheLimiter() throws Exception {
        trustedActor();
        for (String value : List.of("0", "-1", "not-a-number")) {
            environment.withProperty("test.technical.budget", value);
            unavailable("configured");
        }
        verifyNoInteractions(redis);
    }
    private void unavailable(String method) {
        assertThatThrownBy(() -> aspect.enforceRateLimit(point, policy(method)))
                .isInstanceOfSatisfying(AppException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                    assertThat(ex.getMessage()).doesNotContain("secret-host");
                });
    }
    static class Policies {
        @RateLimit(keyPrefix="legacy:") void legacy() {}
        @RateLimit(keyPrefix="actor:", actorScoped=true) void actor() {}
        @RateLimit(keyPrefix="configured:", actorScoped=true, limitProperty="test.technical.budget") void configured() {}
    }
}
