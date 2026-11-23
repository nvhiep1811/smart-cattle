package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.auth.api.AuthMembershipView;
import java.util.List;
import java.util.UUID;

/** Hints for self-service setup; every subsequent command rechecks current permissions. */
public record AccountOnboardingDto(List<AuthMembershipView> memberships, boolean canCreateFarm,
        boolean freeAvailable, UUID allocatedFreeFarmId, boolean legacyOwner,
        long ownedFarmCount, int maxOwnedFarms) { }
