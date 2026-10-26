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
    private final JdbcTemplate jdbc;

    record Scan(String objectKey, String mediaType, UUID createdBy) { }

    /** Locks the scan row; a scan of another farm reads as missing. */
    Scan lockScan(UUID farm, UUID id) {
        return jdbc.query("SELECT image_object_key,media_type,created_by FROM diagnosis_records WHERE farm_id=? AND id=? FOR UPDATE",
                        (r, n) -> new Scan(r.getString(1), r.getString(2), r.getObject(3, UUID.class)), farm, id)
                .stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Scan not found"));
    }

    void locate(UUID farm, UUID id, Location location, UUID actor, Instant at) {
        jdbc.update("""
                UPDATE diagnosis_records SET body_side=?,body_region=?,body_x=?,body_y=?,located_by=?,located_at=?
                WHERE farm_id=? AND id=?
                """, location.side().name(), location.region().name(), location.x(), location.y(), actor,
                Timestamp.from(at), farm, id);
    }
}
