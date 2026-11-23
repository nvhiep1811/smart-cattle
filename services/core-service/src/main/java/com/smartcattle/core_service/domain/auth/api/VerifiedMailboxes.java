package com.smartcattle.core_service.domain.auth.api;

import java.util.Optional;
import java.util.UUID;

/** Current mailbox possession proof, not the CODE worker activation flag. Never exposes another account's inbox API. */
public interface VerifiedMailboxes {
    Optional<String> current(UUID userId);
}
