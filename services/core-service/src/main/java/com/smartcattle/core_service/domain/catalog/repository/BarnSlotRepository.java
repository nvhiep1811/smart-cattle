package com.smartcattle.core_service.domain.catalog.repository;

import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.DailyGain;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.LatestHealth;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SkinScan;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotCattle;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.Temperature;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.Vaccination;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Slot numbers of active cattle; callers hold the farm lock before writing. */
@Repository
@RequiredArgsConstructor
public class BarnSlotRepository {
    private final JdbcTemplate jdbc;

    private static final String ACTIVE_CATTLE = "c.status='ACTIVE' AND c.deleted_at IS NULL";

    public record Location(UUID barnId, Integer slotNo, boolean active) { }

    public Location location(UUID farm, UUID cattle) {
        return jdbc.query("SELECT c.barn_id,c.slot_no,(" + ACTIVE_CATTLE + ") active FROM cattle c WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL",
                (r, n) -> new Location(r.getObject("barn_id", UUID.class), r.getObject("slot_no", Integer.class), r.getBoolean("active")),
                farm, cattle).stream().findFirst().orElseThrow(CattleNotFoundException::new);
    }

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

    public void assign(UUID farm, UUID cattle, Integer slot) {
        jdbc.update("UPDATE cattle SET slot_no=?,updated_at=now() WHERE farm_id=? AND id=?", slot, farm, cattle);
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

    /** Occupied slots of every barn in the farm, ascending. */
    public Map<UUID, List<Integer>> occupied(UUID farm) {
        Map<UUID, List<Integer>> out = new HashMap<>();
        jdbc.query("SELECT c.barn_id,c.slot_no FROM cattle c WHERE c.farm_id=? AND c.slot_no IS NOT NULL AND " + ACTIVE_CATTLE
                + " ORDER BY c.barn_id,c.slot_no", r -> {
            out.computeIfAbsent(r.getObject("barn_id", UUID.class), k -> new ArrayList<>()).add(r.getInt("slot_no"));
        }, farm);
        return out;
    }

    public List<SlotCattle> cattle(UUID farm, UUID barn) {
        return jdbc.query("""
                SELECT c.id,c.code,c.breed,c.sex,c.slot_no,coalesce(g.weight_kg,i.initial_weight_kg) weight,g.measured_at,
                  h.id health_id,h.severity,h.observed_at,h.symptoms,h.temperature
                FROM cattle c
                LEFT JOIN LATERAL (SELECT x.weight_kg,x.measured_at FROM growth_records x
                    WHERE x.farm_id=c.farm_id AND x.cattle_id=c.id ORDER BY x.measured_at DESC LIMIT 1) g ON true
                LEFT JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                LEFT JOIN LATERAL (SELECT x.id,x.severity,x.observed_at,x.symptoms,x.temperature FROM health_records x
                    WHERE x.farm_id=c.farm_id AND x.cattle_id=c.id ORDER BY x.observed_at DESC,x.created_at DESC LIMIT 1) h ON true
                WHERE c.farm_id=? AND c.barn_id=? AND %s
                ORDER BY c.slot_no NULLS LAST,c.code
                """.formatted(ACTIVE_CATTLE), (r, n) -> {
            UUID health = r.getObject("health_id", UUID.class);
            return new SlotCattle(r.getObject("id", UUID.class), r.getString("code"), r.getString("breed"),
                    Sex.valueOf(r.getString("sex")), r.getObject("slot_no", Integer.class), r.getBigDecimal("weight"),
                    r.getObject("measured_at", LocalDateTime.class),
                    health == null ? null : new LatestHealth(health, Severity.valueOf(r.getString("severity")),
                            r.getObject("observed_at", LocalDateTime.class), r.getString("symptoms"), r.getBigDecimal("temperature")),
                    null);
        }, farm, barn);
    }

    private static final String IN_BARN = "SELECT c.id FROM cattle c WHERE c.farm_id=? AND c.barn_id=? AND " + ACTIVE_CATTLE;

    /** Latest recorded temperature since {@code from}, per animal of the barn. */
    public Map<UUID, Temperature> temperatures(UUID farm, UUID barn, LocalDateTime from) {
        Map<UUID, Temperature> out = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (h.cattle_id) h.cattle_id,h.temperature,h.observed_at FROM health_records h
                WHERE h.farm_id=? AND h.cattle_id IN (%s) AND h.temperature IS NOT NULL AND h.observed_at>=?
                ORDER BY h.cattle_id,h.observed_at DESC,h.created_at DESC
                """.formatted(IN_BARN), r -> {
            out.put(r.getObject("cattle_id", UUID.class),
                    new Temperature(r.getBigDecimal("temperature"), r.getObject("observed_at", LocalDateTime.class)));
        }, farm, farm, barn, from);
        return out;
    }

    /** First and last weigh-in on different days in [from, to), per animal of the barn. */
    public Map<UUID, DailyGain> dailyGains(UUID farm, UUID barn, LocalDateTime from, LocalDateTime to) {
        Map<UUID, DailyGain> out = new HashMap<>();
        jdbc.query("""
                WITH w AS (
                  SELECT g.cattle_id,g.measured_at,g.weight_kg,
                    row_number() OVER (PARTITION BY g.cattle_id ORDER BY g.measured_at) first_rank,
                    row_number() OVER (PARTITION BY g.cattle_id ORDER BY g.measured_at DESC) last_rank
                  FROM growth_records g WHERE g.farm_id=? AND g.cattle_id IN (%s) AND g.measured_at>=? AND g.measured_at<?)
                SELECT f.cattle_id,l.weight_kg-f.weight_kg gain,l.measured_at::date-f.measured_at::date days
                FROM w f JOIN w l ON l.cattle_id=f.cattle_id AND f.first_rank=1 AND l.last_rank=1
                WHERE l.measured_at::date>f.measured_at::date
                """.formatted(IN_BARN), r -> {
            BigDecimal gain = r.getBigDecimal("gain");
            int days = r.getInt("days");
            out.put(r.getObject("cattle_id", UUID.class),
                    new DailyGain(gain.divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP), gain, days));
        }, farm, farm, barn, from, to);
        return out;
    }

    /** Worst health record in [from, to), latest first among equals, per animal of the barn. */
    public Map<UUID, Cases> cases(UUID farm, UUID barn, LocalDateTime from, LocalDateTime to) {
        Map<UUID, Cases> out = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (h.cattle_id) h.cattle_id,h.severity,h.symptoms,h.observed_at FROM health_records h
                WHERE h.farm_id=? AND h.cattle_id IN (%s) AND h.observed_at>=? AND h.observed_at<?
                ORDER BY h.cattle_id,CASE h.severity WHEN 'SEVERE' THEN 0 WHEN 'MODERATE' THEN 1 ELSE 2 END,h.observed_at DESC
                """.formatted(IN_BARN), r -> {
            out.put(r.getObject("cattle_id", UUID.class), new Cases(Severity.valueOf(r.getString("severity")),
                    r.getString("symptoms"), r.getObject("observed_at", LocalDateTime.class)));
        }, farm, farm, barn, from, to);
        return out;
    }

    /**
     * Animals of the barn that are part of any vaccination plan or have a dose on record: pending doses already
     * due before {@code today}, the next pending dose and the last dose given.
     */
    public Map<UUID, Vaccination> vaccinations(UUID farm, UUID barn, LocalDate today) {
        Map<UUID, Vaccination> out = new HashMap<>();
        jdbc.query("""
                SELECT c.id,
                  (SELECT count(*) FROM vaccination_targets t JOIN vaccination_schedules s ON s.farm_id=t.farm_id AND s.id=t.schedule_id
                    WHERE t.farm_id=c.farm_id AND t.cattle_id=c.id AND t.selected AND t.status='PENDING'
                      AND s.status IN ('PLANNED','IN_PROGRESS') AND s.scheduled_date<?) overdue,
                  n.vaccine_name next_vaccine,n.scheduled_date next_date,v.vaccine_name last_vaccine,v.vaccinated_at last_at
                FROM cattle c
                LEFT JOIN LATERAL (SELECT s.vaccine_name,s.scheduled_date FROM vaccination_targets t
                    JOIN vaccination_schedules s ON s.farm_id=t.farm_id AND s.id=t.schedule_id
                    WHERE t.farm_id=c.farm_id AND t.cattle_id=c.id AND t.selected AND t.status='PENDING'
                      AND s.status IN ('PLANNED','IN_PROGRESS') AND s.scheduled_date>=?
                    ORDER BY s.scheduled_date LIMIT 1) n ON true
                LEFT JOIN LATERAL (SELECT x.vaccine_name,x.vaccinated_at FROM vaccination_records x
                    WHERE x.farm_id=c.farm_id AND x.cattle_id=c.id ORDER BY x.vaccinated_at DESC LIMIT 1) v ON true
                WHERE c.farm_id=? AND c.barn_id=? AND %s
                  AND (v.vaccinated_at IS NOT NULL OR EXISTS (SELECT 1 FROM vaccination_targets t
                    WHERE t.farm_id=c.farm_id AND t.cattle_id=c.id AND t.selected))
                """.formatted(ACTIVE_CATTLE), r -> {
            out.put(r.getObject("id", UUID.class), new Vaccination(r.getInt("overdue"), r.getString("next_vaccine"),
                    r.getObject("next_date", LocalDate.class), r.getString("last_vaccine"),
                    r.getObject("last_at", LocalDateTime.class)));
        }, today, today, farm, barn);
        return out;
    }

    /** Latest AI skin scan since {@code from}, per animal of the barn. */
    public Map<UUID, SkinScan> skinScans(UUID farm, UUID barn, Instant from) {
        Map<UUID, SkinScan> out = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (d.cattle_id) d.cattle_id,d.predicted_label,d.disease_name,d.confidence,d.analyzed_at
                FROM diagnosis_records d WHERE d.farm_id=? AND d.cattle_id IN (%s) AND d.analyzed_at>=?
                ORDER BY d.cattle_id,d.analyzed_at DESC
                """.formatted(IN_BARN), r -> {
            out.put(r.getObject("cattle_id", UUID.class), new SkinScan(r.getString("predicted_label"), r.getString("disease_name"),
                    r.getBigDecimal("confidence"), r.getTimestamp("analyzed_at").toInstant()));
        }, farm, farm, barn, Timestamp.from(from));
        return out;
    }
}
