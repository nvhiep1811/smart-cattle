package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpRequestRateLimiterTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final Context actor = new Context(UUID.randomUUID(), UUID.randomUUID(), "fixture-client", Set.of("mcp.read"));
    private final McpRequestRateLimiter limiter = new McpRequestRateLimiter(redis, new McpTrafficProperties(2, 3, 4), metrics);

    @Test void anUnavailableRedisResultFailsClosedAsUnavailableNotAsAnExhaustedAllowance() {
        when(redis.<Long>execute(any(), anyList(), any(), any(), any(), any())).thenReturn(null);
        assertThatThrownBy(() -> limiter.check(actor)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(metrics.get("mcp.http.admission").tag("outcome", "unavailable").counter().count()).isEqualTo(1);
    }
    @Test void storageFailureCannotExposeItsSensitiveExceptionOrAllowARequest() {
        when(redis.<Long>execute(any(), anyList(), any(), any(), any(), any())).thenThrow(new IllegalStateException("PRIVATE storage detail"));
        assertThatThrownBy(() -> limiter.check(actor)).isInstanceOfSatisfying(AppException.class, failure -> {
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
            assertThat(failure.getMessage()).doesNotContain("PRIVATE"); assertThat(failure.getCause()).isNull();
        });
    }
}
