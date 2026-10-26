package com.smartcattle.core_service.domain.platform.account;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

import java.util.Map;
import java.util.Set;

public record ChangeAccountStatusRequest(boolean enabled, long expectedVersion, String reason) {
    public ChangeAccountStatusRequest {
        if (expectedVersion < 0 || reason == null || reason.isBlank() || reason.length() > 500
                || reason.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        reason = reason.strip();
    }

    public static ChangeAccountStatusRequest from(Map<String, Object> body) {
        if (body == null || !body.keySet().equals(Set.of("enabled", "expectedVersion", "reason"))
                || !(body.get("enabled") instanceof Boolean enabled)
                || !(body.get("reason") instanceof String reason)
                || !(body.get("expectedVersion") instanceof Number version)
                || !(version instanceof Integer || version instanceof Long)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return new ChangeAccountStatusRequest(enabled, version.longValue(), reason);
    }
}
