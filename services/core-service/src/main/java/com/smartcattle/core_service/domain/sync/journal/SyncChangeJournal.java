package com.smartcattle.core_service.domain.sync.journal;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Producers authorize and lock the farm BEFORE domain rows, then append before commit.
 * This internal journal is not an authorization boundary or a public sync endpoint.
 */
@Service
@RequiredArgsConstructor
public class SyncChangeJournal {
    private static final int MAX_PAYLOAD_BYTES = 256 * 1024;
    private final SyncChangeLogRepository repository;
    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public long append(SyncChange change) {
        if (change == null || change.farmId() == null || change.entityType() == null
                || change.entityId() == null || change.operation() == null) {
            throw new IllegalArgumentException("Incomplete internal sync event");
        }
        if (change.operation() == SyncChange.Operation.DELETE) {
            if (change.payload() != null) throw new IllegalArgumentException("Tombstone must not contain payload");
        } else if (change.payload() == null || !change.payload().isObject()
                || mapper.writeValueAsBytes(change.payload()).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Sync projection must be an object within 256 KiB");
        }
        // Same lock order as producers; it also stabilizes metadata changed under the farm lock.
        jdbc.queryForObject("select id from farms where id=? for update", UUID.class, change.farmId());
        if (change.changedBy() != null && !Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from farm_memberships where farm_id=? and user_id=?)
                """, Boolean.class, change.farmId(), change.changedBy()))) {
            throw new IllegalArgumentException("Sync actor does not belong to farm");
        }
        if (change.deviceId() != null && (change.changedBy() == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sync_devices d join farm_memberships m on m.id=d.farm_membership_id
                    where d.id=? and d.user_id=? and m.user_id=d.user_id and m.farm_id=?)
                """, Boolean.class, change.deviceId(), change.changedBy(), change.farmId())))) {
            throw new IllegalArgumentException("Sync device does not belong to actor and farm");
        }
        long sequence = repository.nextSequence(change.farmId());
        repository.insert(sequence, change);
        return sequence;
    }
}
