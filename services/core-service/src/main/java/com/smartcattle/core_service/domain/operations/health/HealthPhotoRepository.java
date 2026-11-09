package com.smartcattle.core_service.domain.operations.health;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The photos bound to a health report, in the order they were bound. */
@Repository
@RequiredArgsConstructor
public class HealthPhotoRepository {
    private final JdbcTemplate jdbc;

    public record BoundPhoto(UUID id, String fileName, String mediaType, long bytes, String state) {}

    public List<BoundPhoto> photos(UUID farm, UUID record) {
        return jdbc.query("""
                SELECT a.id, a.file_name, a.verified_media_type, a.actual_bytes, a.state
                FROM health_record_photo_links l JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE l.farm_id=? AND l.health_record_id=? AND a.state='BOUND' ORDER BY l.position
                """, (r, n) -> new BoundPhoto(r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getLong(4), r.getString(5)),
                farm, record);
    }

    public boolean exists(UUID farm, UUID record) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM health_records WHERE farm_id=? AND id=?)",
                Boolean.class, farm, record));
    }
}
