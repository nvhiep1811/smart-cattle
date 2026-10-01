package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.ApiResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** More specific than the shared AppException handler; all other errors keep their existing mapping. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class AiUsageExceptionHandler {
    private final Clock aiUsageClock;

    public record PendingMetadata(UUID operationId, Instant deadline) {}

    @ExceptionHandler(AiUsageException.class)
    public ResponseEntity<ApiResponse<PendingMetadata>> handle(AiUsageException failure) {
        var code = failure.getErrorCode();
        var response = ResponseEntity.status(code.getHttpStatus());
        PendingMetadata data = null;
        if (failure.operationId() != null) {
            data = new PendingMetadata(failure.operationId(), failure.deadline());
            Duration remaining = Duration.between(aiUsageClock.instant(), failure.deadline());
            long seconds = remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1);
            // Polling is advisory, not permission to redispatch or a promise of completion.
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, Math.min(5, seconds))));
        }
        return response.body(ApiResponse.<PendingMetadata>builder().success(false).code(code.getCode())
                .message(code.getDefaultMessage()).data(data).build());
    }
}
