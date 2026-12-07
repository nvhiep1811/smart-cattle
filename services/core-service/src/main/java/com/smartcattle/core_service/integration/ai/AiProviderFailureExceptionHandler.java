package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.i18n.UiLocale;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Localized 503 contract and optional bounded Retry-After for upstream provider failures and replays. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class AiProviderFailureExceptionHandler {
    private final MessageSource messages;

    public record RetryMetadata(String retryKeyPolicy) {}

    @ExceptionHandler(AiProviderFailure.class)
    public ResponseEntity<ApiResponse<RetryMetadata>> handle(AiProviderFailure failure) {
        ErrorCode code = failure.getErrorCode();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code.getHttpStatus());
        if (failure.retryAfterSeconds() != null && supportsRetryAfter(code)) {
            response.header(HttpHeaders.RETRY_AFTER, Integer.toString(failure.retryAfterSeconds()));
        }
        String message = localizedMessage(code);
        RetryMetadata retry = failure instanceof AiTerminalReplayFailure ? new RetryMetadata("NEW_KEY") : null;
        return response.body(ApiResponse.<RetryMetadata>builder().success(false).code(code.getCode())
                .message(message).data(retry).build());
    }

    private String localizedMessage(ErrorCode code) {
        if (supportsLocalizedKey(code)) {
            return messages.getMessage("ai.provider.error." + code.getCode(), null,
                    code.getDefaultMessage(), UiLocale.current());
        }
        return code.getDefaultMessage();
    }

    private static boolean supportsRetryAfter(ErrorCode code) {
        return code == ErrorCode.AI_PROVIDER_RATE_LIMITED || code == ErrorCode.AI_PROVIDER_CIRCUIT_OPEN;
    }

    private static boolean supportsLocalizedKey(ErrorCode code) {
        return code == ErrorCode.SERVICE_UNAVAILABLE
                || code == ErrorCode.AI_PROVIDER_RATE_LIMITED
                || code == ErrorCode.AI_PROVIDER_CIRCUIT_OPEN;
    }
}
