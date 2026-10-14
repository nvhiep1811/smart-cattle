package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Atomic sliding windows for server-verified identities. Never consumes inference usage. */
@Component @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpRequestRateLimiter {
    private final StringRedisTemplate redis;
    private final McpTrafficProperties properties;
    private final MeterRegistry metrics;
    private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
            local time=redis.call('TIME'); local now=time[1]*1000+math.floor(time[2]/1000)
            for i=1,3 do
              redis.call('ZREMRANGEBYSCORE',KEYS[i],'-inf',now-60000)
              if redis.call('ZCARD',KEYS[i])>=tonumber(ARGV[i]) then return 0 end
            end
            for i=1,3 do redis.call('ZADD',KEYS[i],now,ARGV[4]); redis.call('PEXPIRE',KEYS[i],60000) end
            return 1
            """, Long.class);
    public void check(Context context) {
        if (context == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        String prefix = "mcp:http:{mcp}:";
        try {
            Long result = redis.execute(WINDOW, List.of(prefix + "user:" + context.actorId(), prefix + "farm:" + context.farmId(), prefix + "client:" + context.clientId()),
                    properties.userPerMinute().toString(), properties.farmPerMinute().toString(), properties.clientPerMinute().toString(), UUID.randomUUID().toString());
            if (result == null || result != 0 && result != 1) {
                metrics.counter("mcp.http.admission", "outcome", "unavailable").increment();
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            }
            if (result == 0) {
                metrics.counter("mcp.http.admission", "outcome", "limited").increment();
                throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
            }
            metrics.counter("mcp.http.admission", "outcome", "allowed").increment();
        } catch (AppException denied) { throw denied; }
        catch (RuntimeException unavailable) {
            metrics.counter("mcp.http.admission", "outcome", "unavailable").increment();
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
