package com.smartcattle.core_service.domain.auth.api;

import java.util.UUID;

/** Stable account JSON values, independent of Farm persistence types and role enums. */
public record AuthMembershipView(UUID id, UUID farmId, String farmName, String role,
        String status, String farmStatus) { }
