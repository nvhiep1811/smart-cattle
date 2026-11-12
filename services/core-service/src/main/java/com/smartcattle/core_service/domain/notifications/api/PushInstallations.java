package com.smartcattle.core_service.domain.notifications.api;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Internal installation-owner boundary; callers hold the recipient account lock in their transaction. */
public interface PushInstallations {
    record Reference(UUID id, UUID userId, long generation, byte[] fingerprint) {
        public Reference { fingerprint = fingerprint.clone(); }
        @Override public byte[] fingerprint() { return fingerprint.clone(); }
        @Override public String toString() { return "Reference[redacted]"; }
    }
    record Destination(String token, Locale locale) {
        @Override public String toString() { return "Destination[redacted]"; }
    }
    List<Reference> candidates(UUID user, long tokenVersion, Long cutoff);
    Optional<Destination> resolve(Reference reference, long tokenVersion, Long cutoff);
    void lock(Reference reference);
    boolean disable(Reference reference, Instant at);
}
