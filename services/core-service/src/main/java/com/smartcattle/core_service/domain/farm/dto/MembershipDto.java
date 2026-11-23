package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.entity.*;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonProperty;

public record MembershipDto(UUID id, UUID farmId, String farmName, @JsonProperty("role") FarmRole farmRole,
                            FarmMembership.Status status, Farm.Status farmStatus) {
    public static MembershipDto from(FarmMembership membership) {
        return new MembershipDto(membership.getId(), membership.getFarm().getId(), membership.getFarm().getName(),
                membership.getFarmRole(), membership.getStatus(), membership.getFarm().getStatus());
    }
}
