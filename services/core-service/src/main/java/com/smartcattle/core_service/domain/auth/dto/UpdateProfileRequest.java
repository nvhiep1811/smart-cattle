package com.smartcattle.core_service.domain.auth.dto;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

import java.util.Map;

/** Only non-security profile fields may be changed through self-service. */
public record UpdateProfileRequest(String displayName) {
    public UpdateProfileRequest {
        if (displayName == null) throw new AppException(ErrorCode.INVALID_INPUT);
        displayName = displayName.strip();
        if (displayName.isBlank() || displayName.length() > 150
                || displayName.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }

    public static UpdateProfileRequest from(Map<String, Object> fields) {
        if (fields == null || fields.size() != 1 || !(fields.get("displayName") instanceof String name)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return new UpdateProfileRequest(name);
    }
}
