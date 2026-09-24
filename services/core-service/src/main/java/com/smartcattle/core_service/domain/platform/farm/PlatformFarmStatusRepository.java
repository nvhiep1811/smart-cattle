package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformFarmStatusRepository {
    private final JdbcTemplate jdbc;

    public record State(String status, long version) { }

    public State lock(UUID id) {
        return jdbc.query("SELECT status,version FROM farms WHERE id=? FOR UPDATE",
                        (rs, row) -> new State(rs.getString("status"), rs.getLong("version")), id)
                .stream().findFirst().orElseThrow(PlatformFarmNotFoundException::new);
    }

    public void updateAndAudit(UUID id, State before, String target, String reason, UUID actor) {
        int updated = jdbc.update("UPDATE farms SET status=?,version=version+1 WHERE id=? AND version=?",
                target, id, before.version());
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "Farm was changed by another request");
        jdbc.update("""
                INSERT INTO farm_status_audit_logs
                    (id,farm_id,actor_id,from_status,to_status,from_version,to_version,reason)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), id, actor, before.status(), target,
                before.version(), before.version() + 1, reason);
    }
}
