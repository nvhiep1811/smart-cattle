package com.smartcattle.core_service.domain.diagnosis.image;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class DiagnosisImageReadRepository {
    private final JdbcTemplate jdbc;

    public Optional<ImageObject> findGrantedImage(UUID actor, UUID farm, UUID diagnosis, long tokenVersion, long generation) {
        return jdbc.query("""
            SELECT d.image_object_key,d.media_type FROM diagnosis_records d
            JOIN farms f ON f.id=d.farm_id JOIN farm_memberships m ON m.farm_id=f.id AND m.user_id=?
            JOIN users u ON u.id=m.user_id
            WHERE d.farm_id=? AND d.id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true
                AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                AND u.token_version=?
                AND (m.required_after_authentication_generation IS NULL OR m.required_after_authentication_generation<?)
            """, (r,i) -> new ImageObject(r.getString(1),r.getString(2)), actor,farm,diagnosis,tokenVersion,generation)
            .stream().findFirst();
    }

    public record ImageObject(String objectKey, String mediaType) { }
}
