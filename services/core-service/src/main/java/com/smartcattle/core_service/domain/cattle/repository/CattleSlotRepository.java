package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Where an animal stands in its barn; callers hold the farm lock before writing. */
@Repository
@RequiredArgsConstructor
public class CattleSlotRepository {
    private final JdbcTemplate jdbc;

    private static final String ACTIVE_CATTLE = "c.status='ACTIVE' AND c.deleted_at IS NULL";

    public record Location(UUID barnId, Integer slotNo, boolean active) { }

    public Location location(UUID farm, UUID cattle) {
        return jdbc.query("SELECT c.barn_id,c.slot_no,(" + ACTIVE_CATTLE + ") active FROM cattle c WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL",
                (r, n) -> new Location(r.getObject("barn_id", UUID.class), r.getObject("slot_no", Integer.class), r.getBoolean("active")),
                farm, cattle).stream().findFirst().orElseThrow(CattleNotFoundException::new);
    }

    public void assign(UUID farm, UUID cattle, Integer slot) {
        jdbc.update("UPDATE cattle SET slot_no=?,updated_at=now() WHERE farm_id=? AND id=?", slot, farm, cattle);
    }
}
