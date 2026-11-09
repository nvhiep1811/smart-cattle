package com.smartcattle.core_service.domain.farm.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Owner-only setup projection; it is not a business-access or subscription grant. */
public record FarmSetupDto(UUID id, String name, String address, String countryCode,
                           String provinceCode, Status status, long version) {
    public record Update(long expectedVersion, boolean namePresent, String name,
                         boolean addressPresent, String address, boolean countryPresent, String countryCode,
                         boolean provincePresent, String provinceCode) {
        private static final Set<String> FIELDS = Set.of("expectedVersion", "name", "address", "countryCode", "provinceCode");

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Update from(Map<String, Object> fields) {
            if (fields == null || fields.size() < 2 || fields.keySet().stream().anyMatch(key -> !FIELDS.contains(key))) {
                throw new IllegalArgumentException("Setup requires a version and supported metadata fields");
            }
            Object version = fields.get("expectedVersion");
            if (!(version instanceof Integer) && !(version instanceof Long)) {
                throw new IllegalArgumentException("expectedVersion must be a nonnegative integer");
            }
            long expected = ((Number) version).longValue();
            if (expected < 0 || fields.entrySet().stream().anyMatch(entry -> !entry.getKey().equals("expectedVersion")
                    && entry.getValue() != null && !(entry.getValue() instanceof String))) {
                throw new IllegalArgumentException("Unsupported setup field value");
            }
            return new Update(expected, fields.containsKey("name"), (String) fields.get("name"),
                    fields.containsKey("address"), (String) fields.get("address"),
                    fields.containsKey("countryCode"), (String) fields.get("countryCode"),
                    fields.containsKey("provinceCode"), (String) fields.get("provinceCode"));
        }
    }
}
