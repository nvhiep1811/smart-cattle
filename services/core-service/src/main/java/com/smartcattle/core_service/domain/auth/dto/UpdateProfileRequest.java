package com.smartcattle.core_service.domain.auth.dto;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

import java.util.Map;
import java.util.Set;

/**
 * Only non-security profile fields may be changed through self-service: the display name and the language
 * the apps and emails use. Either may be sent alone; any other field rejects the whole request.
 */
public record UpdateProfileRequest(String displayName, String locale) {
    /** Languages both apps ship; kept in step with users_locale_supported (V150). */
    public static final Set<String> LOCALES = Set.of("vi", "en");
    private static final Set<String> FIELDS = Set.of("displayName", "locale");

    public UpdateProfileRequest {
        if (displayName == null && locale == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (displayName != null) {
            displayName = displayName.strip();
            if (displayName.isBlank() || displayName.length() > 150
                    || displayName.codePoints().anyMatch(Character::isISOControl)) {
                throw new AppException(ErrorCode.INVALID_INPUT);
            }
        }
        if (locale != null && !LOCALES.contains(locale)) throw new AppException(ErrorCode.INVALID_INPUT);
    }

    /** A name change alone; farm worker management validates names with the same rules. */
    public UpdateProfileRequest(String displayName) {
        this(requireName(displayName), null);
    }

    private static String requireName(String displayName) {
        if (displayName == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return displayName;
    }

    public static UpdateProfileRequest from(Map<String, Object> fields) {
        if (fields == null || fields.isEmpty() || !FIELDS.containsAll(fields.keySet())) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return new UpdateProfileRequest(text(fields, "displayName"), text(fields, "locale"));
    }

    // A present key must hold a string; null or a number is a malformed request, not "leave unchanged".
    private static String text(Map<String, Object> fields, String key) {
        if (!fields.containsKey(key)) return null;
        if (!(fields.get(key) instanceof String value)) throw new AppException(ErrorCode.INVALID_INPUT);
        return value;
    }
}
