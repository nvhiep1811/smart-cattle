package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Channel;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Additional recipient limit, independent of login failures and the controller's actor/IP limits. */
@Component @RequiredArgsConstructor
public class MembershipInvitationTargetThrottle {
    private final StringRedisTemplate redis;
    private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now-900000)
            if redis.call('ZCARD',KEYS[1])>=3 then return 0 end
            redis.call('ZADD',KEYS[1],now,ARGV[1]); redis.call('PEXPIRE',KEYS[1],900000)
            return 1
            """, Long.class);

    public void requireAllowed(Channel channel, String requestedTarget) {
        String key = "farm:membership-invitation-target:" + WorkerInvitationTokens.hash(channel.name() + ":" + requestedTarget);
        try {
            Long admitted = redis.execute(WINDOW, List.of(key), UUID.randomUUID().toString());
            if (admitted == null || admitted != 0 && admitted != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            if (admitted == 0) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        } catch (AppException failure) { throw failure; }
        catch (RuntimeException unavailable) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    }
}
