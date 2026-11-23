package com.smartcattle.core_service.domain.auth.api;

import java.util.UUID;

/** Self-registration provenance, not a global role or proof of current farm permissions. */
public interface OwnerAccountRegistration {
    boolean isVerifiedSelfRegistration(UUID userId);
}
