package com.smartcattle.core_service.integration.approval;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Actual native identity, not a user-supplied actor/farm header. Approve and reject share the same window. */
@Component @RequiredArgsConstructor
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalRateLimiter {
    public enum Operation { READ, DECISION }
    private final StringRedisTemplate redis;
    private final TrustedClientIpResolver addresses;
    private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
            local time=redis.call('TIME'); local now=time[1]*1000+math.floor(time[2]/1000)
            for i=1,#KEYS do
              redis.call('ZREMRANGEBYSCORE',KEYS[i],'-inf',now-60000)
              if redis.call('ZCARD',KEYS[i])>=tonumber(ARGV[1]) then return 0 end
            end
            for i=1,#KEYS do redis.call('ZADD',KEYS[i],now,ARGV[2]); redis.call('PEXPIRE',KEYS[i],60000) end
            return 1
            """, Long.class);
    public void check(UUID actorId, HttpServletRequest request, Operation operation) {
        if (actorId == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        if (request == null || operation == null) throw new AppException(ErrorCode.INVALID_INPUT);
        String prefix = "human:approval:{human-approval}:" + operation.name() + ":";
        admit(List.of(prefix + "actor:" + actorId, prefix + "ip:" + addresses.resolve(request)),
                operation == Operation.READ ? "60" : "20");
    }
    /** Both native login aliases share a trusted-source bucket, independent of supplied usernames. */
    public void checkLogin(HttpServletRequest request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_INPUT);
        admit(List.of("human:approval:{human-approval}:LOGIN:ip:" + addresses.resolve(request)), "5");
    }
    private void admit(List<String> keys, String limit) {
        try {
            Long admitted = redis.execute(WINDOW, keys, limit, UUID.randomUUID().toString());
            if (admitted == null || admitted != 0 && admitted != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            if (admitted == 0) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        } catch (AppException denied) { throw denied; }
        catch (RuntimeException unavailable) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    }
}
