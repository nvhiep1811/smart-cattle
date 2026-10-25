package com.smartcattle.core_service.domain.attachment.web;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Shared per-operation windows across tenant/admin aliases, farms and controller methods. */
@Component
@RequiredArgsConstructor
class AttachmentHttpRateLimiter {
    private final StringRedisTemplate redis;
    private final TrustedClientIpResolver ips;
    private static final DefaultRedisScript<Long> WINDOW=new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            for i=1,2 do
              redis.call('ZREMRANGEBYSCORE',KEYS[i],'-inf',now-60000)
              if redis.call('ZCARD',KEYS[i])>=tonumber(ARGV[1]) then return 0 end
            end
            for i=1,2 do redis.call('ZADD',KEYS[i],now,ARGV[2]); redis.call('PEXPIRE',KEYS[i],60000) end
            return 1
            """,Long.class);
    void check(Caller caller,HttpServletRequest request,String operation,int limit) {
        String prefix="attachment:http:"+operation+":";
        try {
            if(!Long.valueOf(1).equals(redis.execute(WINDOW,List.of(prefix+"ip:"+ips.resolve(request),prefix+"actor:"+caller.userId()),
                    Integer.toString(limit),UUID.randomUUID().toString()))) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        } catch(AppException exception) { throw exception; }
        catch(RuntimeException unavailable) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    }
}
