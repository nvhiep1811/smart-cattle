package com.smartcattle.core_service.domain.auth.api;

import java.util.UUID;

/** Current account authority for platform administration, independent of a particular business command. */
public interface PlatformAdministratorAuthority {
    /** Call after domain locks; retains the current active SUPER_ADMIN account lock until the caller commits. */
    UUID lockCurrentAdministrator();
}
