package com.smartcattle.core_service.domain.sync.journal;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Internal storage. All writes must join the producer transaction. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncChangeLogRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;

    public long nextSequence(UUID farmId) {
        jdbc.queryForObject("select id from farms where id=? for update", UUID.class, farmId);
        jdbc.update("insert into sync_farm_counters(farm_id) values (?) on conflict do nothing", farmId);
        return jdbc.queryForObject("""
                update sync_farm_counters set last_sequence=last_sequence+1
                where farm_id=? returning last_sequence
                """, Long.class, farmId);
    }

    public void insert(long sequence, SyncChange change) {
        jdbc.update("""
                insert into sync_change_logs(farm_id,sequence,entity_type,entity_id,operation,payload,device_id,changed_by)
                values (?,?,?,?,?,?::jsonb,?,?)
                """, change.farmId(), sequence, change.entityType().name(), change.entityId(), change.operation().name(),
                change.payload() == null ? null : mapper.writeValueAsString(change.payload()), change.deviceId(), change.changedBy());
    }

    public long watermark(UUID farmId) {
        return jdbc.queryForObject("select coalesce((select last_sequence from sync_farm_counters where farm_id=?),0)", Long.class, farmId);
    }
}
