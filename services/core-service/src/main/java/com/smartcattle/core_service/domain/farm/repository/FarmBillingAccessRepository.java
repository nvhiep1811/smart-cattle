package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.dto.FarmSetupDto;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Fresh setup/billing authorization and farm-state persistence remain owned by Farm. */
@Repository
@RequiredArgsConstructor
public class FarmBillingAccessRepository {
    private final JdbcTemplate jdbc;

    public record SummaryAccess(UUID membershipId, Status farmStatus, FarmRole role) { }
    public record SetupReceipt(String requestHash, String response, boolean expired) { }

    public FarmSetupDto setup(UUID farm) {
        return jdbc.query("SELECT id,name,address,country_code,province_code,status,version FROM farms WHERE id=?",
                (row, index) -> new FarmSetupDto(row.getObject("id", UUID.class), row.getString("name"), row.getString("address"),
                        row.getString("country_code"), row.getString("province_code"), Status.valueOf(row.getString("status")),
                        row.getLong("version")), farm).stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public Optional<SetupReceipt> setupReceipt(UUID farm, UUID actor, String route, String key) {
        return jdbc.query("""
                SELECT request_hash,response::text,
                    response_redacted_at IS NOT NULL OR created_at<=CURRENT_TIMESTAMP-INTERVAL '90 days' AS expired
                FROM cattle_command_receipts WHERE farm_id=? AND user_id=? AND method='PATCH' AND route=? AND command_key=?
                """, (row, index) -> new SetupReceipt(row.getString(1), row.getString(2), row.getBoolean(3)),
                farm, actor, route, key).stream().findFirst();
    }

    public void updateSetup(FarmSetupDto next, long expectedVersion) {
        int updated = jdbc.update("""
                UPDATE farms SET name=?,address=?,country_code=?,province_code=?,version=version+1
                WHERE id=? AND version=? AND status IN ('ACTIVE','PENDING_ACTIVATION')
                """, next.name(), next.address(), next.countryCode(), next.provinceCode(), next.id(), expectedVersion);
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT);
    }

    public void recordSetup(UUID farm, UUID actor, String route, String key, String hash, String response) {
        jdbc.update("""
                INSERT INTO cattle_command_receipts(farm_id,user_id,method,route,command_key,request_hash,response)
                VALUES (?,?,'PATCH',?,?,?,?::jsonb)
                """, farm, actor, route, key, hash, response);
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                VALUES (?,?,?,'FARM_SETUP_UPDATED','FARM',?,'Owner updated farm setup metadata')
                """, UUID.randomUUID(), farm, actor, farm);
    }

    public Optional<SummaryAccess> authorizedSummary(UUID farm, UUID user, long tokenVersion) {
        return jdbc.query("""
                SELECT m.id,m.farm_role,f.status FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                JOIN users u ON u.id=m.user_id WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE'
                  AND (f.status='ACTIVE' OR (f.status='PENDING_ACTIVATION' AND m.farm_role='FARM_OWNER'))
                  AND u.enabled=true AND u.platform_role IS NULL AND u.token_version=?
                """, (row, index) -> new SummaryAccess(row.getObject("id", UUID.class), Status.valueOf(row.getString("status")),
                FarmRole.valueOf(row.getString("farm_role"))), farm, user, tokenVersion).stream().findFirst();
    }

    public Optional<UUID> authorizedMembership(UUID farm, UUID user, long tokenVersion) {
        return jdbc.query("""
                SELECT m.id FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND m.farm_role='FARM_OWNER'
                  AND f.status IN ('ACTIVE','PENDING_ACTIVATION') AND u.enabled=true
                  AND u.platform_role IS NULL AND u.token_version=?
                """, (row, index) -> row.getObject(1, UUID.class), farm, user, tokenVersion).stream().findFirst();
    }

    public Optional<UUID> authorizedResolutionOwner(UUID farm, UUID user, long tokenVersion) {
        return jdbc.query("""
                SELECT m.id FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND m.farm_role='FARM_OWNER'
                  AND u.enabled=true AND u.platform_role IS NULL AND u.token_version=?
                """, (row, index) -> row.getObject(1, UUID.class), farm, user, tokenVersion).stream().findFirst();
    }

    public Status lockFarm(UUID farm) {
        return jdbc.query("SELECT status FROM farms WHERE id=? FOR UPDATE", (row, index) -> Status.valueOf(row.getString(1)), farm)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public void activatePending(UUID farm) {
        int changed = jdbc.update("UPDATE farms SET status='ACTIVE',version=version+1 WHERE id=? AND status='PENDING_ACTIVATION'", farm);
        if (changed == 0 && lockFarm(farm) != Status.ACTIVE) throw new AppException(ErrorCode.FORBIDDEN);
    }
}
