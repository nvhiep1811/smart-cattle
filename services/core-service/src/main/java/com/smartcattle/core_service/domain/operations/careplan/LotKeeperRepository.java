package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Keeper;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.LotKeeping;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** A lot's keepers over time: who looks after it, and from which day to which. */
@Repository
@RequiredArgsConstructor
public class LotKeeperRepository {
    private final JdbcTemplate jdbc;

    /** The lot's keepers on a date who still work on the farm, the primary first. */
    public List<UUID> on(UUID farm, UUID batch, LocalDate date) {
        return jdbc.queryForList("""
                SELECT k.membership_id FROM lot_keepers k
                JOIN farm_memberships m ON m.farm_id=k.farm_id AND m.id=k.membership_id AND m.status='ACTIVE'
                WHERE k.farm_id=? AND k.production_batch_id=? AND k.from_date<=? AND (k.to_date IS NULL OR k.to_date>=?)
                ORDER BY CASE k.role WHEN 'PRIMARY' THEN 0 ELSE 1 END, k.created_at
                """, UUID.class, farm, batch, date, date);
    }

    /** Every keeper the lot has had and will have, oldest first. */
    public List<Keeper> list(UUID farm, UUID batch) {
        return jdbc.query("""
                SELECT membership_id, role, from_date, to_date FROM lot_keepers
                WHERE farm_id=? AND production_batch_id=? ORDER BY from_date, CASE role WHEN 'PRIMARY' THEN 0 ELSE 1 END
                """, (r, n) -> new Keeper(r.getObject(1, UUID.class), r.getString(2), r.getObject(3, LocalDate.class),
                r.getObject(4, LocalDate.class)), farm, batch);
    }

    /** New keepers from a date: rows starting then or later go, the ones before end the day before. */
    public void replaceFrom(UUID farm, UUID batch, List<UUID> members, LocalDate from, UUID actor) {
        jdbc.update("DELETE FROM lot_keepers WHERE farm_id=? AND production_batch_id=? AND from_date>=?", farm, batch, from);
        jdbc.update("UPDATE lot_keepers SET to_date=? WHERE farm_id=? AND production_batch_id=? AND (to_date IS NULL OR to_date>=?)",
                from.minusDays(1), farm, batch, from);
        for (int i = 0; i < members.size(); i++)
            jdbc.update("""
                    INSERT INTO lot_keepers(id,farm_id,production_batch_id,membership_id,role,from_date,created_by)
                    VALUES (?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), farm, batch, members.get(i), i == 0 ? "PRIMARY" : "HELPER", from, actor);
    }

    /** One worker, one lot: who of these keeps another running lot on a day from this one on, and which. */
    public List<LotKeeping> keptElsewhere(UUID farm, List<UUID> members, UUID lot, LocalDate from) {
        if (members.isEmpty()) return List.of();
        var args = new ArrayList<Object>(List.of(farm, lot, from));
        args.addAll(members);
        return jdbc.query("""
                SELECT k.membership_id, k.production_batch_id, p.name, k.role FROM lot_keepers k
                JOIN production_batches p ON p.farm_id=k.farm_id AND p.id=k.production_batch_id AND p.status='ACTIVE'
                WHERE k.farm_id=? AND k.production_batch_id<>? AND (k.to_date IS NULL OR k.to_date>=?) AND k.membership_id IN (%s)
                ORDER BY k.from_date
                """.formatted(String.join(",", members.stream().map(m -> "?").toList())), (r, n) -> new LotKeeping(
                r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3), r.getString(4)), args.toArray());
    }

    /** Who keeps each running lot from today on (now or a change ahead). */
    public List<LotKeeping> running(UUID farm, LocalDate today) {
        return jdbc.query("""
                SELECT DISTINCT k.membership_id, k.production_batch_id, p.name, k.role FROM lot_keepers k
                JOIN production_batches p ON p.farm_id=k.farm_id AND p.id=k.production_batch_id AND p.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=k.farm_id AND m.id=k.membership_id AND m.status='ACTIVE'
                WHERE k.farm_id=? AND (k.to_date IS NULL OR k.to_date>=?) ORDER BY p.name
                """, (r, n) -> new LotKeeping(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3), r.getString(4)),
                farm, today);
    }

    /** The running lots this worker keeps from a day on. */
    public List<UUID> lotsKeptBy(UUID farm, UUID member, LocalDate from) {
        return jdbc.queryForList("""
                SELECT DISTINCT k.production_batch_id FROM lot_keepers k
                JOIN production_batches p ON p.farm_id=k.farm_id AND p.id=k.production_batch_id AND p.status='ACTIVE'
                WHERE k.farm_id=? AND k.membership_id=? AND (k.to_date IS NULL OR k.to_date>=?)
                """, UUID.class, farm, member, from);
    }

    /** Whether the lot is running (a finished lot keeps who it had). */
    public boolean running(UUID farm, UUID lot) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND id=? AND status='ACTIVE')", Boolean.class, farm, lot));
    }

    /** How many of these are the farm's active field workers. */
    public int fieldWorkers(UUID farm, List<UUID> members) {
        if (members.isEmpty()) return 0;
        var args = new ArrayList<Object>(List.of(farm));
        args.addAll(members);
        Integer found = jdbc.queryForObject("""
                SELECT count(*) FROM farm_memberships WHERE farm_id=? AND status='ACTIVE' AND farm_role='FIELD_WORKER'
                AND id IN (%s)
                """.formatted(String.join(",", members.stream().map(m -> "?").toList())), Integer.class, args.toArray());
        return found == null ? 0 : found;
    }

    /** The days of the lot's plan already handed out, from a date on. */
    public List<LocalDate> handedDays(UUID farm, UUID batch, LocalDate from) {
        return jdbc.queryForList("""
                SELECT DISTINCT plan_date FROM work_task_specs WHERE farm_id=? AND production_batch_id=? AND plan_date>=?
                ORDER BY plan_date
                """, LocalDate.class, farm, batch, from);
    }
}
