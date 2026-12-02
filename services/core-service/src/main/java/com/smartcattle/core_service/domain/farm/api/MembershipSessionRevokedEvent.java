package com.smartcattle.core_service.domain.farm.api;

import java.util.UUID;

/**
 * Domain event published when a worker's farm session is revoked (remote sign-out, suspend, or offboard).
 * Listeners observing after commit can notify live client streams without creating a domain cycle back into farm.
 */
public record MembershipSessionRevokedEvent(UUID farmId, UUID userId) { }
