package com.smartcattle.core_service.domain.auth.api;

import java.util.List;
import java.util.UUID;

/** Account response projection only; never proof of current farm authorization. */
public interface AccountMemberships {
    List<AuthMembershipView> listForUser(UUID userId);
}
