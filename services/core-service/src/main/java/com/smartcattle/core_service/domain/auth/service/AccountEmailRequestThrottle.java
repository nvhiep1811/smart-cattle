package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.RegistrationEmailThrottle;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Target limit supplements controller IP/actor limits; never shares password-failure buckets. */
@Component
@RequiredArgsConstructor
public class AccountEmailRequestThrottle implements RegistrationEmailThrottle {
    private final StringRedisTemplate redis;
    private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
            local time=redis.call('TIME'); local now=time[1]*1000+math.floor(time[2]/1000)
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now-900000)
            if redis.call('ZCARD',KEYS[1])>=3 then return 0 end
            redis.call('ZADD',KEYS[1],now,ARGV[1]); redis.call('PEXPIRE',KEYS[1],900000)
            return 1
            """, Long.class);

    @Override
    public void requireAllowed(String normalizedEmail) {
        String key = "auth:account-email-window:" + AccountVerificationTokens.hash("email-target", normalizedEmail);
        try {
            Long admitted = redis.execute(WINDOW, List.of(key), UUID.randomUUID().toString());
            if (admitted == null || admitted != 0 && admitted != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            if (admitted == 0) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        } catch (AppException failure) { throw failure; }
        catch (RuntimeException unavailable) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    }
}
