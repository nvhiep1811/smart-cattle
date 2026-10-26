package com.smartcattle.core_service.common.aspect;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.env.Environment;
import org.springframework.core.convert.ConversionException;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.UUID;

@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final StringRedisTemplate stringRedisTemplate;
    private final TrustedClientIpResolver clientIpResolver;
    private final Environment environment;

    @Around("@annotation(rateLimit)")
    public Object enforceRateLimit(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        HttpServletRequest request = getCurrentHttpRequest();
        String clientIp = clientIpResolver.resolve(request);
        String methodName = joinPoint.getSignature().toLongString();
        int limit = configuredLimit(rateLimit);
        UUID actor = rateLimit.actorScoped() ? authenticatedActor() : null;
        // Keep the legacy IP key/algorithm. Actor identity never comes from route/body/headers.
        checkWindow(rateLimit.keyPrefix() + clientIp + ":" + methodName, rateLimit, limit);
        if (actor != null) {
            checkWindow(rateLimit.keyPrefix() + "actor:" + actor + ":" + methodName, rateLimit, limit);
        }

        return joinPoint.proceed();
    }

    private int configuredLimit(RateLimit policy) {
        try {
            int limit = policy.limitProperty().isBlank() ? policy.limit()
                    : environment.getProperty(policy.limitProperty(), Integer.class, policy.limit());
            if (limit < 1 || policy.durationSeconds() < 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            return limit;
        } catch (IllegalArgumentException | ConversionException invalidConfiguration) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    private UUID authenticatedActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || user.getId() == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        return user.getId();
    }

    private void checkWindow(String key, RateLimit policy, int limit) {
        Long count;
        try {
            count = stringRedisTemplate.execute(WINDOW, List.of(key),
                    String.valueOf(policy.durationSeconds() * 1000L), String.valueOf(limit), UUID.randomUUID().toString());
        } catch (DataAccessException unavailable) {
            // Do not log endpoint/credential details from the Redis exception or principal identity.
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        if (count == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        if (count > limit) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
    }

    private HttpServletRequest getCurrentHttpRequest() {
        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            return attributes.getRequest();
        }
        throw new IllegalStateException("No current HTTP request context found");
    }

    private static final DefaultRedisScript<Long> WINDOW =
            new DefaultRedisScript<>("""
                local t = redis.call('TIME')
                local now = t[1] * 1000 + math.floor(t[2] / 1000)
                redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - tonumber(ARGV[1]))
                local count = redis.call('ZCARD', KEYS[1])
                if count >= tonumber(ARGV[2]) then return count + 1 end
                redis.call('ZADD', KEYS[1], now, ARGV[3])
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
                return count + 1
                """, Long.class);
}
