package com.smartcattle.core_service.domain.sync.cursor;

import com.smartcattle.core_service.domain.sync.ack.SyncAckDtos;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncCursorRepository {
    private final JdbcTemplate jdbc;

    public Instant insert(String hash, Binding binding, int protocol, long sequence) {
        return jdbc.queryForObject("""
                INSERT INTO sync_cursors(token_hash,device_id,farm_id,user_id,membership_id,
                    farm_role,scope_version,protocol_version,sequence)
                VALUES (?,?,?,?,?,?,?,?,?) RETURNING expires_at
                """, (r, n) -> r.getTimestamp(1).toInstant(), hash, binding.deviceId(), binding.farmId(),
                binding.userId(), binding.membershipId(), binding.farmRole(), binding.scopeVersion(), protocol, sequence);
    }

    public Optional<StoredCursor> find(String hash, Binding binding) {
        return jdbc.query("""
                SELECT sequence,scope_version,farm_role,protocol_version,expires_at<=clock_timestamp() AS expired
                FROM sync_cursors
                WHERE token_hash=? AND device_id=? AND farm_id=? AND user_id=? AND membership_id=?
                """, (r, n) -> new StoredCursor(r.getLong("sequence"), r.getLong("scope_version"),
                        r.getString("farm_role"), r.getInt("protocol_version"), r.getBoolean("expired")),
                hash, binding.deviceId(), binding.farmId(), binding.userId(), binding.membershipId())
                .stream().findFirst();
    }

    public Position position(UUID farmId) {
        return jdbc.queryForObject("""
                SELECT coalesce((SELECT last_sequence FROM sync_farm_counters WHERE farm_id=?),0) AS watermark,
                       coalesce((SELECT retention_floor FROM sync_farm_counters WHERE farm_id=?),0) AS floor
                """, (r, n) -> new Position(r.getLong("watermark"), r.getLong("floor")), farmId, farmId);
    }

    public SyncAckDtos.Response acknowledge(Binding binding, long sequence) {
        return jdbc.queryForObject("""
                UPDATE sync_devices SET last_ack_sequence=greatest(last_ack_sequence,?),
                    last_sync_at=greatest(last_sync_at,clock_timestamp()), updated_at=clock_timestamp()
                WHERE id=? AND user_id=? AND farm_membership_id=? AND status='ACTIVE'
                RETURNING last_ack_sequence,last_sync_at
                """, (r, n) -> new SyncAckDtos.Response(r.getLong(1), r.getTimestamp(2).toInstant()),
                sequence, binding.deviceId(), binding.userId(), binding.membershipId());
    }

    public record StoredCursor(long sequence, long scopeVersion, String farmRole, int protocolVersion, boolean expired) { }
    public record Position(long watermark, long floor) { }
}
