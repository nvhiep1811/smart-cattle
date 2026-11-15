package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;

import java.util.UUID;

/** Server-side normalization from farm-scoped cattle code or UUID into a validated cattle UUID. */
final class CattleReadIdentifiers {
    private CattleReadIdentifiers() { }

    static UUID require(CattleCodeLookup lookup, UUID farmId, ReadArguments intent) {
        if (intent == null || intent.search() != null || intent.from() != null || intent.to() != null
                || intent.unreadOnly() != null || intent.missingField() != null) {
            throw invalid();
        }
        UUID resolved = resolve(lookup, farmId, intent, true);
        if (resolved == null) {
            throw invalid();
        }
        return resolved;
    }

    static UUID optional(CattleCodeLookup lookup, UUID farmId, ReadArguments intent, boolean canonicalUuidOnly) {
        if (intent == null) {
            throw invalid();
        }
        return resolve(lookup, farmId, intent, !canonicalUuidOnly);
    }

    private static UUID resolve(CattleCodeLookup lookup, UUID farmId, ReadArguments intent, boolean allowLegacyUuid) {
        boolean hasId = intent.resourceId() != null;
        boolean hasCode = intent.cattleCode() != null;
        if (hasId && hasCode) {
            throw invalid();
        }
        if (hasId) {
            try {
                UUID parsed = UUID.fromString(intent.resourceId());
                if (!allowLegacyUuid && !parsed.toString().equalsIgnoreCase(intent.resourceId())) {
                    throw invalid();
                }
                return parsed;
            } catch (IllegalArgumentException exception) {
                throw invalid();
            }
        }
        if (!hasCode) {
            return null;
        }
        String code = intent.cattleCode();
        if (code.isBlank() || code.trim().length() > 64 || containsControl(code)) {
            throw invalid();
        }
        if (lookup == null) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Cattle code lookup unavailable");
        }
        var candidates = lookup.exactReadCandidates(farmId, code.trim());
        if (candidates.isEmpty()) {
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Cattle not found");
        }
        if (candidates.size() > 1) {
            throw new AppException(ErrorCode.CONFLICT, "Ambiguous cattle code");
        }
        return candidates.getFirst().id();
    }

    private static boolean containsControl(String value) {
        return value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7F);
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
    }
}
