package com.smartcattle.core_service.domain.farm.api;

import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import java.util.UUID;

/** Membership-local revocation; does not revoke the account or grant business admission. */
public interface MembershipSessionAccess {
    void require(UUID farmId, UUID userId);
    void require(UUID farmId, AuthenticationOrigin origin);
    void lock(UUID farmId, AuthenticationOrigin origin);
    void revoke(UUID farmId, UUID membershipId, UUID userId);
}
