package com.smartcattle.core_service.domain.catalog.repository;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Slot numbers of active cattle in a barn; callers hold the farm lock before writing. */
@Repository
@RequiredArgsConstructor
public class BarnSlotRepository {
    private final JdbcTemplate jdbc;

    private static final String ACTIVE_CATTLE = "c.status='ACTIVE' AND c.deleted_at IS NULL";

    /** The active animal standing in the slot, if any. */
    public Optional<UUID> holder(UUID farm, UUID barn, int slot) {
        return jdbc.queryForList("SELECT c.id FROM cattle c WHERE c.farm_id=? AND c.barn_id=? AND c.slot_no=? AND " + ACTIVE_CATTLE,
                UUID.class, farm, barn, slot).stream().findFirst();
    }

    public Optional<Integer> lowestFree(UUID farm, UUID barn, int capacity) {
        return jdbc.queryForList("""
                SELECT s FROM generate_series(1,?) s
                WHERE NOT EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=? AND c.barn_id=? AND c.slot_no=s AND %s)
                ORDER BY s LIMIT 1
                """.formatted(ACTIVE_CATTLE), Integer.class, capacity, farm, barn).stream().findFirst();
    }

    public int highestTaken(UUID farm, UUID barn) {
        Integer max = jdbc.queryForObject("SELECT max(c.slot_no) FROM cattle c WHERE c.farm_id=? AND c.barn_id=? AND " + ACTIVE_CATTLE,
                Integer.class, farm, barn);
        return max == null ? 0 : max;
    }

    /** Group housing: the barn's active cattle leave their slots. */
    public void clear(UUID farm, UUID barn) {
        jdbc.update("UPDATE cattle c SET slot_no=NULL,updated_at=now() WHERE c.farm_id=? AND c.barn_id=? AND c.slot_no IS NOT NULL AND "
                + ACTIVE_CATTLE, farm, barn);
    }

    /** Active cattle without a slot take the free slots in order, by code. Occupancy never exceeds capacity. */
    public void seat(UUID farm, UUID barn, int capacity) {
        jdbc.update("""
                WITH free AS (
                  SELECT s slot_no,row_number() OVER (ORDER BY s) rn FROM generate_series(1,?) s
                  WHERE NOT EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=? AND c.barn_id=? AND c.slot_no=s AND %1$s)),
                waiting AS (
                  SELECT c.id,row_number() OVER (ORDER BY c.code,c.id) rn FROM cattle c
                  WHERE c.farm_id=? AND c.barn_id=? AND c.slot_no IS NULL AND %1$s)
                UPDATE cattle t SET slot_no=f.slot_no,updated_at=now()
                FROM waiting w JOIN free f ON f.rn=w.rn WHERE t.farm_id=? AND t.id=w.id
                """.formatted(ACTIVE_CATTLE), capacity, farm, barn, farm, barn, farm);
    }
}
