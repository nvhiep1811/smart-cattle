package com.smartcattle.core_service.domain.sync.device;

import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.Device;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.Platform;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.RegisterRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SyncDeviceRepository {
    private final JdbcTemplate jdbc;

    public Optional<Device> register(UUID user, UUID membership, RegisterRequest request) {
        return jdbc.query("""
                INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version)
                VALUES (?,?,?,?,?,?)
                ON CONFLICT (user_id,farm_membership_id,installation_id) DO UPDATE
                SET app_version=EXCLUDED.app_version, updated_at=CURRENT_TIMESTAMP
                WHERE sync_devices.status='ACTIVE' AND sync_devices.platform=EXCLUDED.platform
                RETURNING *
                """, this::map, UUID.randomUUID(), user, membership, request.installationId(),
                request.platform().name(), request.appVersion().strip()).stream().findFirst();
    }

    public Optional<Device> revoke(UUID user, UUID membership, UUID id) {
        return jdbc.query("""
                UPDATE sync_devices SET status='REVOKED',
                    updated_at=CASE WHEN status='ACTIVE' THEN CURRENT_TIMESTAMP ELSE updated_at END
                WHERE id=? AND user_id=? AND farm_membership_id=? RETURNING *
                """, this::map, id, user, membership).stream().findFirst();
    }

    private Device map(ResultSet row, int index) throws SQLException {
        var last = row.getTimestamp("last_sync_at");
        return new Device(row.getObject("id", UUID.class), row.getObject("installation_id", UUID.class),
                Platform.valueOf(row.getString("platform")), row.getString("app_version"), row.getString("status"),
                last == null ? null : last.toInstant(), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant());
    }
}
