package com.smartcattle.core_service.domain.sync.changes;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.Operation;
import com.smartcattle.core_service.domain.sync.changes.SyncChangesDtos.Item;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncChangesRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public List<Entry> scan(Binding binding, long after, long through, int limit) {
        var exactReader = json.reader().with(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        // Limit BEFORE visibility filtering. Permission queries cannot rebuild event payloads.
        return jdbc.query("""
                WITH batch AS MATERIALIZED (
                    SELECT * FROM sync_change_logs WHERE farm_id=? AND sequence>? AND sequence<=?
                    ORDER BY sequence LIMIT ?
                )
                SELECT l.*, CASE
                    WHEN a.is_owner THEN true
                    WHEN l.entity_type='FEEDING_SCHEDULE' THEN
                        l.payload->>'assignedMembershipId'=a.member::text AND EXISTS (
                            SELECT 1 FROM feeding_schedules s WHERE s.farm_id=l.farm_id AND s.id=l.entity_id
                            AND s.assigned_membership_id=a.member)
                    WHEN l.entity_type='CARE_SCHEDULE' THEN
                        l.payload->>'assignedMembershipId'=a.member::text AND EXISTS (
                            SELECT 1 FROM care_schedules s WHERE s.farm_id=l.farm_id AND s.id=l.entity_id
                            AND s.assigned_membership_id=a.member)
                    WHEN l.entity_type='VACCINATION_SCHEDULE' THEN
                        l.payload->>'assignedMembershipId'=a.member::text AND EXISTS (
                            SELECT 1 FROM vaccination_schedules s WHERE s.farm_id=l.farm_id AND s.id=l.entity_id
                            AND s.assigned_membership_id=a.member)
                    WHEN l.entity_type='WORK_TASK' THEN
                        l.payload->>'assignedMembershipId'=a.member::text AND EXISTS (
                            SELECT 1 FROM work_tasks t WHERE t.farm_id=l.farm_id AND t.id=l.entity_id
                            AND t.assigned_membership_id=a.member)
                    WHEN l.entity_type='VACCINATION_TARGET' THEN EXISTS (
                        SELECT 1 FROM vaccination_schedules s WHERE s.farm_id=l.farm_id
                        AND s.id::text=l.payload->>'scheduleId' AND s.assigned_membership_id=a.member)
                    ELSE true END AS visible
                FROM batch l CROSS JOIN (SELECT ?::uuid AS member, ?::boolean AS is_owner) a
                ORDER BY l.sequence
                """, (r, n) -> {
                    EntityType entityType;
                    Operation operation;
                    try {
                        entityType = EntityType.valueOf(r.getString("entity_type"));
                        operation = Operation.valueOf(r.getString("operation"));
                    } catch (IllegalArgumentException ex) {
                        // A newer/unsupported journal event cannot be skipped or exposed as a server error.
                        throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
                    }
                    String payload = r.getString("payload");
                    return new Entry(new Item(r.getLong("sequence"), entityType,
                            r.getObject("entity_id", UUID.class), operation,
                            r.getTimestamp("changed_at").toInstant(), payload == null ? null : exactReader.readTree(payload)),
                            r.getBoolean("visible"));
                }, binding.farmId(), after, through, limit, binding.membershipId(), binding.farmRole().equals("FARM_OWNER"));
    }

    public record Entry(Item item, boolean visible) { }
}
