package com.smartcattle.core_service.domain.farm.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class FarmCreationDtos {
    private FarmCreationDtos() { }

    public record Request(@NotBlank @Size(max = 150) String name,
                          @Size(max = 500) String address,
                          @Pattern(regexp = "[A-Z]{2}") String countryCode,
                          @Pattern(regexp = "[0-9]{2}") String provinceCode) {
        private static final Set<String> FIELDS = Set.of("name", "address", "countryCode", "provinceCode");

        // Preserve JSON types before mapping: the shared mapper otherwise coerces numbers to strings.
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Request from(Map<String, Object> fields) {
            if (fields == null || fields.keySet().stream().anyMatch(key -> !FIELDS.contains(key))
                    || fields.values().stream().anyMatch(value -> value != null && !(value instanceof String))) {
                throw new IllegalArgumentException("Unsupported farm creation request");
            }
            return new Request((String) fields.get("name"), (String) fields.get("address"),
                    (String) fields.get("countryCode"), (String) fields.get("provinceCode"));
        }
    }

    /** Creation snapshot for idempotent replay; current access is obtained from the farm state API. */
    public record Created(UUID farmId, UUID membershipId, String farmStatus, String accessState) {
        public Created(UUID farmId, UUID membershipId) { this(farmId, membershipId, "ACTIVE", "ACTIVE"); }
    }
}
