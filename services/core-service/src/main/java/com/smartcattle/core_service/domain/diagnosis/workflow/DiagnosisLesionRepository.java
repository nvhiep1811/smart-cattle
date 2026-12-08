package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Location;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Where on the animal a saved skin scan was taken; farm-scoped rows of diagnosis_records. */
@Repository
@RequiredArgsConstructor
class DiagnosisLesionRepository {
    private static final String LOCATION_AUTHORITY = """
            WHERE d.farm_id=? AND d.id=? AND m.farm_id=d.farm_id AND m.user_id=?
                AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true AND u.email_verified=true
                AND u.platform_role IS NULL AND u.token_version=?
                AND (m.required_after_authentication_generation IS NULL OR m.required_after_authentication_generation<?)
                AND (m.farm_role='FARM_OWNER' OR (m.farm_role='FIELD_WORKER' AND d.created_by=m.user_id))
            """;
    private final JdbcTemplate jdbc;

    record Scan(String objectKey, String mediaType, UUID createdBy) { }

    /** Locks the scan row; a scan of another farm reads as missing. */
    Scan lockScan(UUID farm, UUID id) {
        return jdbc.query("SELECT image_object_key,media_type,created_by FROM diagnosis_records WHERE farm_id=? AND id=? FOR UPDATE",
                        (r, n) -> new Scan(r.getString(1), r.getString(2), r.getObject(3, UUID.class)), farm, id)
                .stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Scan not found"));
    }

    boolean locate(UUID farm, UUID id, Location location, UUID actor, long tokenVersion, long generation, Instant at) {
        return jdbc.update("""
                UPDATE diagnosis_records d SET body_side=?,body_region=?,body_x=?,body_y=?,located_by=?,located_at=?
                FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                """ + LOCATION_AUTHORITY, location.side().name(), location.region().name(), location.x(), location.y(), actor,
                Timestamp.from(at), farm, id, actor, tokenVersion, generation) == 1;
    }

    boolean canLocate(UUID farm, UUID id, UUID actor, long tokenVersion, long generation) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM diagnosis_records d
                    JOIN farm_memberships m ON m.farm_id=d.farm_id
                    JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                """ + LOCATION_AUTHORITY + ")", Boolean.class, farm, id, actor, tokenVersion, generation));
    }
}
