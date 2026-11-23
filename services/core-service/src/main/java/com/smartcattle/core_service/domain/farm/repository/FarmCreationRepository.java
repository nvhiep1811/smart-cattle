package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Created;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Creation-only journal and account-scoped serialization; no provider or tenant policy ownership. */
@Repository
@RequiredArgsConstructor
public class FarmCreationRepository {
    private final JdbcTemplate jdbc;

    public record Actor(boolean enabled, boolean emailVerified, long tokenVersion, String platformRole) { }
    public record Receipt(String requestHash, int fingerprintVersion, Created result, boolean expired) { }

    public Actor lockActor(UUID user) {
        return actor(user, true);
    }

    public Actor actor(UUID user) { return actor(user, false); }

    private Actor actor(UUID user, boolean lock) {
        return jdbc.query("SELECT enabled,email_verified,token_version,platform_role FROM users WHERE id=?"
                + (lock ? " FOR UPDATE" : ""), (row, index) -> new Actor(row.getBoolean("enabled"), row.getBoolean("email_verified"),
                row.getLong("token_version"), row.getString("platform_role")), user).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
    }

    public boolean ownsActiveFarm(UUID user, UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                WHERE m.user_id=? AND m.farm_id=? AND m.farm_role='FARM_OWNER'
                  AND m.status='ACTIVE' AND f.status='ACTIVE')
                """, Boolean.class, user, farm));
    }

    public long countOwned(UUID user) {
        return jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Long.class, user);
    }

    public boolean ownsSelectableFarm(UUID user, UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                WHERE m.user_id=? AND m.farm_id=? AND m.farm_role='FARM_OWNER'
                  AND m.status='ACTIVE' AND f.status IN ('ACTIVE','PENDING_ACTIVATION'))
                """, Boolean.class, user, farm));
    }

    public Optional<Receipt> receipt(UUID user, UUID key) {
        return jdbc.query("""
                SELECT request_hash,fingerprint_version,farm_id,membership_id,initial_farm_status,initial_access_state,
                       created_at <= CURRENT_TIMESTAMP-INTERVAL '90 days' AS expired
                FROM farm_creation_receipts WHERE user_id=? AND command_key=?
                """, (row, index) -> new Receipt(row.getString("request_hash"), row.getInt("fingerprint_version"),
                new Created(row.getObject("farm_id", UUID.class), row.getObject("membership_id", UUID.class),
                        row.getString("initial_farm_status"), row.getString("initial_access_state")),
                row.getBoolean("expired")), user, key).stream().findFirst();
    }

    public boolean canReplay(UUID user, Created result) {
        // Decision-time read only. Never acquire another existing farm lock after the actor lock.
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                WHERE m.id=? AND m.farm_id=? AND m.user_id=? AND m.farm_role='FARM_OWNER'
                  AND m.status='ACTIVE' AND f.status IN ('ACTIVE','PENDING_ACTIVATION'))
                """, Boolean.class, result.membershipId(), result.farmId(), user));
    }

    public void record(UUID user, UUID key, String hash, int fingerprintVersion, UUID authorizingFarm, Created result) {
        jdbc.update("""
                INSERT INTO farm_creation_receipts(user_id,command_key,request_hash,fingerprint_version,
                    authorizing_farm_id,farm_id,membership_id,initial_farm_status,initial_access_state)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, user, key, hash, fingerprintVersion, authorizingFarm, result.farmId(), result.membershipId(),
                result.farmStatus(), result.accessState());
    }
}
