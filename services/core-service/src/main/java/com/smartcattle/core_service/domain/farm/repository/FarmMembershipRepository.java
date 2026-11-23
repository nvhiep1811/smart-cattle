package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.*;

public interface FarmMembershipRepository extends JpaRepository<FarmMembership, UUID> {
    @EntityGraph(attributePaths = {"farm"})
    Optional<FarmMembership> findByFarmIdAndUserId(UUID farmId, UUID userId);
    @EntityGraph(attributePaths = {"farm"})
    List<FarmMembership> findByUserId(UUID userId);
    @EntityGraph(attributePaths = {"user", "farm"})
    List<FarmMembership> findByFarmId(UUID farmId);
    @EntityGraph(attributePaths = {"user"})
    Page<FarmMembership> findByFarmIdAndFarmRole(UUID farmId, FarmRole farmRole, Pageable pageable);
    Optional<FarmMembership> findByIdAndFarmId(UUID id, UUID farmId);
}
