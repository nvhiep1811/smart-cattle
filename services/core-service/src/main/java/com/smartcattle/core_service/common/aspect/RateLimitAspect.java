package com.smartcattle.core_service.common.aspect;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.UUID;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final StringRedisTemplate stringRedisTemplate;
    private final TrustedClientIpResolver clientIpResolver;

    @Around("@annotation(rateLimit)")
    public Object enforceRateLimit(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        HttpServletRequest request = getCurrentHttpRequest();
        String clientIp = clientIpResolver.resolve(request);
        String methodName = joinPoint.getSignature().toLongString();
        String redisKey = rateLimit.keyPrefix() + clientIp + ":" + methodName;

        Long currentCount = stringRedisTemplate.execute(WINDOW, List.of(redisKey),
                String.valueOf(rateLimit.durationSeconds() * 1000L), String.valueOf(rateLimit.limit()), UUID.randomUUID().toString());
        if (currentCount == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);

        if (currentCount != null && currentCount > rateLimit.limit()) {
            log.warn("Rate limit exceeded for IP {} on method {}: {} requests in {}s", 
                    clientIp, methodName, currentCount, rateLimit.durationSeconds());
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        }

        return joinPoint.proceed();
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
