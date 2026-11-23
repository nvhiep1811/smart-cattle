package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.entity.User;
import java.time.Duration;

/** Owner-handed password reset codes for activated workers, redeemed through POST /auth/reset-password. */
public interface AuthWorkerPasswordResets {
    /**
     * Makes {@code code} a one-time reset capability for this activated account, valid for {@code ttl} and bound to
     * its current password; the account's previous worker code stops working. The caller holds the farm and account
     * locks and has checked that the account is not shared with another farm.
     */
    void issue(User user, String code, Duration ttl);
}
