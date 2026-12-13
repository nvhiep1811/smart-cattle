package com.smartcattle.core_service.domain.auth.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

public final class AccountRegistrationDtos {
    private AccountRegistrationDtos() { }

    public record Register(@NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{3,50}") String username,
                           @NotBlank @Email @Size(max = 150) String email,
                           @Size(min = 8, max = 72) String password,
                           @Size(max = 150) String displayName) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Register from(Map<String, Object> fields) {
            requireFields(fields, Set.of("username", "email", "password", "displayName"));
            return new Register((String) fields.get("username"), (String) fields.get("email"),
                    (String) fields.get("password"), (String) fields.get("displayName"));
        }
        @Override public String toString() { return "AccountRegistration[redacted]"; }
    }

    public record Confirm(@NotBlank @Size(max = 256) String token,
                          @NotBlank @Size(min = 8, max = 72) String password,
                          @NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{3,50}") String username,
                          @Size(max = 150) String displayName) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Confirm from(Map<String, Object> fields) {
            requireFields(fields, Set.of("token", "password", "username", "displayName"));
            return new Confirm((String) fields.get("token"), (String) fields.get("password"),
                    (String) fields.get("username"), (String) fields.get("displayName"));
        }
        @Override public String toString() { return "AccountConfirmation[redacted]"; }
    }

    public record Resend(@NotBlank @Email @Size(max = 150) String email) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Resend from(Map<String, Object> fields) {
            requireFields(fields, Set.of("email"));
            return new Resend((String) fields.get("email"));
        }
        @Override public String toString() { return "AccountEmailRequest[redacted]"; }
    }

    private static void requireFields(Map<String, Object> fields, Set<String> allowed) {
        if (fields == null || fields.keySet().stream().anyMatch(key -> !allowed.contains(key))
                || fields.values().stream().anyMatch(value -> value != null && !(value instanceof String))) {
            throw new IllegalArgumentException("Invalid account registration payload");
        }
    }
}
