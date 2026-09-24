package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface FarmMembershipRepository extends JpaRepository<FarmMembership, UUID> {
    @EntityGraph(attributePaths = {"farm"})
    Optional<FarmMembership> findByFarmIdAndUserId(UUID farmId, UUID userId);
    @EntityGraph(attributePaths = {"farm"})
    List<FarmMembership> findByUserId(UUID userId);
    @EntityGraph(attributePaths = {"user", "farm"})
    List<FarmMembership> findByFarmId(UUID farmId);
    Optional<FarmMembership> findByIdAndFarmId(UUID id, UUID farmId);
}
