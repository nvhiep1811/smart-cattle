package com.smartcattle.core_service.domain.operations.careplan;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** What handing out a day of the plans needs: each lot's animals and barns, the barns' people and their load. */
@Repository
@RequiredArgsConstructor
public class CarePlanDayRepository {
    private final JdbcTemplate jdbc;

    public record Lot(String name, int heads, List<UUID> barns) {}

    /** The barns' names, in name order. */
    public List<String> barnNames(UUID farm, List<UUID> barns) {
        if (barns.isEmpty()) return List.of();
        return jdbc.queryForList("SELECT name FROM barns WHERE farm_id=? AND id = ANY(?) ORDER BY name", String.class,
                farm, barns.toArray(UUID[]::new));
    }

    /** Whether the lot still runs: an ended lot (sold out, closed) keeps its plan as history but gets no work. */
    public boolean running(UUID farm, UUID batch) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND id=? AND status='ACTIVE')",
                Boolean.class, farm, batch));
    }

    public Lot lot(UUID farm, UUID batch) {
        String name = jdbc.queryForObject("SELECT name FROM production_batches WHERE farm_id=? AND id=?", String.class, farm, batch);
        // A placed lot counts the animals in its barns; one watched in isolation is not at the lot's trough.
        var rows = jdbc.queryForList("""
                SELECT c.barn_id FROM cattle c JOIN production_batches pb ON pb.farm_id=c.farm_id AND pb.id=c.production_batch_id
                WHERE c.farm_id=? AND c.production_batch_id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL
                  AND (pb.barn_id IS NULL OR EXISTS(SELECT 1 FROM lot_barns lb WHERE lb.farm_id=c.farm_id AND lb.production_batch_id=pb.id AND lb.barn_id=c.barn_id))
                """, UUID.class, farm, batch);
        return new Lot(name, rows.size(), rows.stream().filter(java.util.Objects::nonNull).distinct().sorted().toList());
    }

    /** The name of a plan task's feed or medicine, when it names one. */
    public String itemName(UUID farm, UUID feed, UUID medicine) {
        if (feed != null) return jdbc.query("SELECT name FROM feed_types WHERE farm_id=? AND id=?", (r, n) -> r.getString(1), farm, feed)
                .stream().findFirst().orElse(null);
        if (medicine != null) return jdbc.query("SELECT name FROM medications WHERE farm_id=? AND id=?", (r, n) -> r.getString(1), farm, medicine)
                .stream().findFirst().orElse(null);
        return null;
    }

    /**
     * The active keepers that day of the lot a cow belongs to, the primary first (1 chuồng = 1 lô): a cow in isolation
     * keeps its lot, so its lot's keepers look after it there too.
     */
    public List<UUID> cowKeepers(UUID farm, UUID cattle, LocalDate date) {
        return jdbc.queryForList("""
                SELECT k.membership_id FROM cattle c
                JOIN lot_keepers k ON k.farm_id=c.farm_id AND k.production_batch_id=c.production_batch_id
                JOIN farm_memberships m ON m.farm_id=k.farm_id AND m.id=k.membership_id AND m.status='ACTIVE'
                WHERE c.farm_id=? AND c.id=? AND k.from_date<=? AND (k.to_date IS NULL OR k.to_date>=?)
                ORDER BY CASE k.role WHEN 'PRIMARY' THEN 0 ELSE 1 END, k.created_at
                """, UUID.class, farm, cattle, date, date);
    }

    public record Window(LocalDateTime from, LocalDateTime to) {
        public boolean overlaps(Window o) { return from.isBefore(o.to) && o.from.isBefore(to); }
    }

    /** Each person's occupied time on the day, from their live work (the same windows the time check reserves). */
    public Map<UUID, List<Window>> busy(UUID farm, LocalDate date) {
        var out = new HashMap<UUID, List<Window>>();
        jdbc.query("""
                SELECT assigned_membership_id, COALESCE(planned_starts_at, scheduled_at),
                    COALESCE(planned_ends_at, scheduled_at + INTERVAL '30 minutes')
                FROM work_tasks WHERE farm_id=? AND scheduled_at >= ? AND scheduled_at < ? AND status <> 'CANCELLED'
                """, r -> {
            out.computeIfAbsent(r.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(new Window(r.getObject(2, LocalDateTime.class), r.getObject(3, LocalDateTime.class)));
        }, farm, date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        return out;
    }
}
