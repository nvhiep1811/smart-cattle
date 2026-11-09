package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FreeEligibility;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Owns durable eligibility proofs, independent of mutable subscription catalog/usage rows. */
@Repository
@RequiredArgsConstructor
public class OwnerFreeAllocationRepository {
    private final JdbcTemplate jdbc;

    public boolean policyActive() {
        return "ACTIVE".equals(phase(false));
    }

    /** Shared barrier held through creation/claim; operator cutover takes the same row exclusively. */
    public boolean lockCreationPolicy() {
        return "ACTIVE".equals(phase(true));
    }

    private String phase(boolean lock) {
        String phase = jdbc.queryForObject("SELECT phase FROM onboarding_policy_cutovers WHERE singleton"
                + (lock ? " FOR SHARE" : ""), String.class);
        if (!"LEGACY".equals(phase) && !"ACTIVE".equals(phase)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        return phase;
    }

    public FreeEligibility inspect(UUID ownerId) {
        return jdbc.query("""
                SELECT u.enabled,u.platform_role,p.phase,a.farm_id,
                    EXISTS(SELECT 1 FROM farm_free_legacy_inventory l WHERE l.owner_user_id=u.id) AS legacy
                FROM users u CROSS JOIN onboarding_policy_cutovers p
                LEFT JOIN owner_free_allocations a ON a.owner_user_id=u.id
                WHERE u.id=? AND p.singleton
                """, (row, index) -> {
                    UUID allocated = row.getObject("farm_id", UUID.class);
                    boolean legacy = row.getBoolean("legacy");
                    boolean eligible = row.getBoolean("enabled") && row.getString("platform_role") == null
                            && "ACTIVE".equals(row.getString("phase")) && allocated == null && !legacy;
                    return new FreeEligibility(eligible, allocated, legacy);
                }, ownerId).stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public void lockEnabledOwner(UUID ownerId) {
        if (jdbc.query("SELECT id FROM users WHERE id=? AND enabled=true AND platform_role IS NULL FOR UPDATE",
                (row, index) -> row.getObject(1, UUID.class), ownerId).isEmpty()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    public boolean ownsAdmissibleFarm(UUID ownerId, UUID farmId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                    WHERE m.user_id=? AND m.farm_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                      AND f.status IN ('ACTIVE','PENDING_ACTIVATION'))
                """, Boolean.class, ownerId, farmId));
    }

    public void insert(UUID ownerId, UUID farmId) {
        jdbc.update("INSERT INTO owner_free_allocations(owner_user_id,farm_id) VALUES (?,?)", ownerId, farmId);
    }

    public boolean hasDefaultProof(UUID farmId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_free_allocations a JOIN farm_memberships m
                    ON m.farm_id=a.farm_id AND m.user_id=a.owner_user_id
                    WHERE a.farm_id=? AND m.farm_role='FARM_OWNER')
                OR EXISTS(SELECT 1 FROM farm_free_legacy_inventory l JOIN farm_memberships m
                    ON m.farm_id=l.farm_id AND m.user_id=l.owner_user_id
                    WHERE l.farm_id=? AND m.farm_role='FARM_OWNER')
                """, Boolean.class, farmId, farmId));
    }
}
