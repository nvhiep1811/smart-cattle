package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FarmOwnerLookup {
    private final JdbcTemplate jdbc;

    public UUID ownerOf(UUID farm) {
        return findOwnerOf(farm).orElseThrow(this::unavailable);
    }

    Optional<UUID> findOwnerOf(UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var owners = jdbc.query("""
                SELECT user_id FROM farm_memberships
                WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE'
                ORDER BY user_id LIMIT 2
                """, (rs, row) -> rs.getObject(1, UUID.class), farm);
        if (owners.size() > 1) throw unavailable();
        return owners.stream().findFirst();
    }

    private AppException unavailable() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Farm must have exactly one active owner");
    }
}
