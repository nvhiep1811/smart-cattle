package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CapacityUsage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class EntitlementUsageRepository {
    private static final String WORKER_ELIGIBILITY = """
            u.enabled=true OR EXISTS(SELECT 1 FROM farm_worker_invitations i
                WHERE i.farm_id=m.farm_id AND i.membership_id=m.id AND i.user_id=m.user_id
                    AND i.status='PENDING' AND i.token_expires_at>?)
            """;
    private final JdbcTemplate jdbc;

    /** All worker-farm locks precede user locks. requiredFarm is included for public token binding checks. */
    public List<UUID> lockWorkerFarms(UUID user, UUID requiredFarm) {
        if (user == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return jdbc.query("""
                SELECT f.id FROM farms f WHERE f.id=?::uuid OR EXISTS(SELECT 1 FROM farm_memberships m
                    WHERE m.farm_id=f.id AND m.user_id=? AND m.farm_role='FIELD_WORKER')
                ORDER BY f.id FOR UPDATE OF f
                """, (rs, row) -> rs.getObject(1, UUID.class), requiredFarm, user);
    }

    /** Caller authorizes the farm. Positive-capacity writers also hold its row lock. */
    public CapacityUsage count(UUID farm, Instant at) {
        if (farm == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM cattle WHERE farm_id=? AND status='ACTIVE' AND deleted_at IS NULL) AS active_cattle,
                    (SELECT count(*) FROM farm_memberships m JOIN users u ON u.id=m.user_id
                        WHERE m.farm_id=? AND m.farm_role='FIELD_WORKER' AND m.status='ACTIVE'
                        AND (%s))
                    + (SELECT count(*) FROM farm_membership_invitations i
                        WHERE i.farm_id=? AND i.status='PENDING' AND i.expires_at>?
                          AND NOT EXISTS(SELECT 1 FROM farm_memberships accepted JOIN users active ON active.id=accepted.user_id
                              WHERE accepted.farm_id=i.farm_id AND accepted.user_id=i.target_user_id
                                AND accepted.farm_role='FIELD_WORKER' AND accepted.status='ACTIVE' AND active.enabled=true)) AS worker_seats
                """.formatted(WORKER_ELIGIBILITY), (rs, row) -> new CapacityUsage(rs.getLong("active_cattle"), rs.getLong("worker_seats")),
                farm, farm, Timestamp.from(at), farm, Timestamp.from(at));
    }

    /** Eligibility if this worker membership were ACTIVE; used for a serialized reactivation delta. */
    public boolean hasWorkerSeatPotential(UUID farm, UUID membership, Instant at) {
        if (farm == null || membership == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id
                    WHERE m.farm_id=? AND m.id=? AND m.farm_role='FIELD_WORKER' AND (%s))
                """.formatted(WORKER_ELIGIBILITY), Boolean.class, farm, membership, Timestamp.from(at)));
    }

    /** Global account enablement adds only ACTIVE, currently unreserved worker memberships. */
    public long workerSeatIncreaseOnAccountEnable(UUID farm, UUID user, Instant at) {
        if (farm == null || user == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return jdbc.queryForObject("""
                SELECT count(*) FROM farm_memberships m JOIN users u ON u.id=m.user_id
                    WHERE m.farm_id=? AND m.user_id=? AND m.farm_role='FIELD_WORKER' AND m.status='ACTIVE'
                        AND NOT (%s)
                """.formatted(WORKER_ELIGIBILITY), Long.class, farm, user, Timestamp.from(at));
    }
}
