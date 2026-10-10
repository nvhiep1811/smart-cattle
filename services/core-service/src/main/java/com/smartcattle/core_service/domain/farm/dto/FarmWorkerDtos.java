package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class FarmWorkerDtos {
    private FarmWorkerDtos() { }

    public record CreateRequest(
            @NotBlank @Size(min = 3, max = 50) String username,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 150) String displayName) { }

    public record StatusRequest(@NotNull Boolean active, @NotNull @Min(0) Long expectedVersion) { }

    @JsonDeserialize(using = ProfileRequestDeserializer.class)
    public record ProfileRequest(String farmDisplayName, long expectedVersion) {
        public ProfileRequest {
            if (expectedVersion < 0) throw new IllegalArgumentException("expectedVersion must be nonnegative");
            if (farmDisplayName != null) farmDisplayName = new UpdateProfileRequest(farmDisplayName).displayName();
        }
    }

    /** Strict only at this endpoint: omitted alias is not an implicit reset. */
    public static final class ProfileRequestDeserializer extends ValueDeserializer<ProfileRequest> {
        @Override public ProfileRequest deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.START_OBJECT)) throw invalid();
            Set<String> seen = new HashSet<>();
            String name = null;
            long version = 0;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (!parser.hasToken(JsonToken.PROPERTY_NAME)) throw invalid();
                String field = parser.currentName();
                if (!seen.add(field)) throw invalid();
                JsonToken token = parser.nextToken();
                switch (field) {
                    case "farmDisplayName" -> {
                        if (token == JsonToken.VALUE_STRING) name = parser.getString();
                        else if (token != JsonToken.VALUE_NULL) throw invalid();
                    }
                    case "expectedVersion" -> {
                        if (token != JsonToken.VALUE_NUMBER_INT) throw invalid();
                        version = parser.getLongValue();
                    }
                    default -> throw invalid();
                }
            }
            if (seen.size() != 2) throw invalid();
            return new ProfileRequest(name, version);
        }
        @Override public ProfileRequest getNullValue(DeserializationContext context) { throw invalid(); }
        private static IllegalArgumentException invalid() {
            return new IllegalArgumentException("Profile requires only farmDisplayName (string or null) and expectedVersion (nonnegative integer)");
        }
    }

    public record WorkerView(UUID id, UUID farmId, UUID userId, String username, String email,
                             String displayName, FarmRole role, FarmMembership.Status status,
                             boolean invitationPending,
                             long version, Instant createdAt, String farmDisplayName) {
        public static WorkerView from(FarmMembership membership) {
            var user = membership.getUser();
            return new WorkerView(membership.getId(), membership.getFarm().getId(), user.getId(),
                    user.getUsername(), user.getEmail(), user.getDisplayName(),
                    membership.getFarmRole(), membership.getStatus(),
                    !user.isEnabled() || !user.isEmailVerified(), membership.getVersion(),
                    membership.getCreatedAt(), membership.getFarmDisplayName());
        }
    }
}
