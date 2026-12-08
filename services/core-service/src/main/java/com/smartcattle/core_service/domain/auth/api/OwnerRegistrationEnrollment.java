package com.smartcattle.core_service.domain.auth.api;

import java.util.UUID;

/** Completes subscription enrollment inside the verified registration transaction. */
public interface OwnerRegistrationEnrollment {
    void grantFreeTerm(UUID owner);
}
