package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class FarmWorkerDtos {
    private FarmWorkerDtos() { }

    public record CreateRequest(
            @NotBlank @Size(min = 3, max = 50) String username,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 150) String displayName) { }

    public record StatusRequest(@NotNull Boolean active, @NotNull @Min(0) Long expectedVersion) { }

    public record WorkerView(UUID id, UUID farmId, UUID userId, String username, String email,
                             String displayName, FarmRole role, FarmMembership.Status status,
                             boolean invitationPending,
                             long version, Instant createdAt) {
        public static WorkerView from(FarmMembership membership) {
            var user = membership.getUser();
            return new WorkerView(membership.getId(), membership.getFarm().getId(), user.getId(),
                    user.getUsername(), user.getEmail(), user.getDisplayName(),
                    membership.getFarmRole(), membership.getStatus(),
                    !user.isEnabled() || !user.isEmailVerified(), membership.getVersion(),
                    membership.getCreatedAt());
        }
    }
}
