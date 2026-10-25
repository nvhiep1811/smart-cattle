package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Item;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.time.Instant;
import java.util.ArrayList;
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
public class SyncBootstrapRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public Instant create(UUID snapshot, Binding binding, long watermark) {
        jdbc.update("DELETE FROM sync_snapshots WHERE device_id=?", binding.deviceId());
        return jdbc.queryForObject("""
                INSERT INTO sync_snapshots(id,device_id,farm_id,user_id,membership_id,farm_role,scope_version,protocol_version,watermark)
                VALUES (?,?,?,?,?,?,?,1,?) RETURNING expires_at
                """, (r, n) -> r.getTimestamp(1).toInstant(), snapshot, binding.deviceId(), binding.farmId(),
                binding.userId(), binding.membershipId(), binding.farmRole(), binding.scopeVersion(), watermark);
    }

    public void insert(UUID snapshot, int previousCount, List<Item> items) {
        var rows = new ArrayList<Object[]>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            rows.add(new Object[]{snapshot, previousCount + i + 1, item.entityType().name(), item.entityId(), json.writeValueAsString(item.data())});
        }
        jdbc.batchUpdate("INSERT INTO sync_snapshot_items(snapshot_id,ordinal,entity_type,entity_id,payload) VALUES (?,?,?,?,?::jsonb)", rows);
    }

    public void finish(UUID snapshot, int count, long bytes) {
        jdbc.update("UPDATE sync_snapshots SET item_count=?,payload_bytes=? WHERE id=?", count, bytes, snapshot);
    }

    public String pageToken(UUID snapshot, int afterOrdinal) {
        String token = SyncSnapshotTokens.create();
        jdbc.update("INSERT INTO sync_snapshot_cursors(token_hash,snapshot_id,after_ordinal) VALUES (?,?,?)",
                SyncSnapshotTokens.hash(token), snapshot, afterOrdinal);
        return token;
    }

    public StoredPage find(String token, Binding binding) {
        return jdbc.query("""
                SELECT s.*,p.after_ordinal,s.expires_at<=clock_timestamp() AS expired
                FROM sync_snapshot_cursors p JOIN sync_snapshots s ON s.id=p.snapshot_id
                WHERE p.token_hash=? AND s.device_id=? AND s.farm_id=? AND s.user_id=? AND s.membership_id=?
                """, (r, n) -> new StoredPage(r.getObject("id", UUID.class), r.getLong("watermark"),
                        r.getInt("item_count"), r.getInt("after_ordinal"), r.getLong("scope_version"),
                        r.getString("farm_role"), r.getInt("protocol_version"), r.getBoolean("expired")),
                SyncSnapshotTokens.hash(token), binding.deviceId(), binding.farmId(), binding.userId(), binding.membershipId())
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.SYNC_CURSOR_INVALID));
    }

    public List<Item> items(UUID snapshot, int afterOrdinal, int limit) {
        var exactReader = json.reader().with(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        return jdbc.query("""
                SELECT entity_type,entity_id,payload::text FROM sync_snapshot_items
                WHERE snapshot_id=? AND ordinal>? ORDER BY ordinal LIMIT ?
                """, (r, n) -> new Item(EntityType.valueOf(r.getString(1)), r.getObject(2, UUID.class), exactReader.readTree(r.getString(3))),
                snapshot, afterOrdinal, limit);
    }
    public record StoredPage(UUID snapshotId, long watermark, int count, int afterOrdinal, long scopeVersion,
            String farmRole, int protocolVersion, boolean expired) { }
}
