package com.smartcattle.core_service.domain.auth.api;

/** One normalized-email budget shared by public registration and verification-resend entrypoints. */
public interface RegistrationEmailThrottle {
    void requireAllowed(String normalizedEmail);
}
