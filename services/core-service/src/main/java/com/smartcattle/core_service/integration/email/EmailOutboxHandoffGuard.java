package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.integration.email.EmailOutboxClaimService.ClaimedEmail;
import java.util.Set;

/** Runs after render/claim commit, immediately before provider IO. A denial must safely defer or cancel its live lease. */
public interface EmailOutboxHandoffGuard {
    Set<EmailTemplate> templates();
    boolean allow(ClaimedEmail claim);
}
