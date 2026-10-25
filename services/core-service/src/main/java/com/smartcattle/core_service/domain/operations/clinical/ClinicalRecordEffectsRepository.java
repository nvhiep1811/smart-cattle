package com.smartcattle.core_service.domain.operations.clinical;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ClinicalRecordEffectsRepository {
    private final JdbcTemplate jdbc;
    public boolean careHasActiveResult(UUID farm,UUID schedule) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM care_records WHERE farm_id=? AND schedule_id=? AND record_status='ACTIVE')",
                Boolean.class,farm,schedule));
    }
    public boolean careScopeActive(UUID farm,UUID record) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT CASE WHEN r.cattle_id IS NOT NULL THEN
                    EXISTS(SELECT 1 FROM cattle c WHERE c.farm_id=r.farm_id AND c.id=r.cattle_id AND c.status='ACTIVE' AND c.deleted_at IS NULL)
                ELSE EXISTS(SELECT 1 FROM barns b WHERE b.farm_id=r.farm_id AND b.id=r.barn_id AND b.status='ACTIVE')
                    AND EXISTS(SELECT 1 FROM cattle c WHERE c.farm_id=r.farm_id AND c.barn_id=r.barn_id AND c.status='ACTIVE' AND c.deleted_at IS NULL)
                END FROM care_records r WHERE r.farm_id=? AND r.id=?
                """,Boolean.class,farm,record));
    }
    public boolean vaccinationCattleActive(UUID farm,UUID record) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM vaccination_records r JOIN cattle c ON c.farm_id=r.farm_id AND c.id=r.cattle_id
                    WHERE r.farm_id=? AND r.id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL)
                """,Boolean.class,farm,record));
    }
}
