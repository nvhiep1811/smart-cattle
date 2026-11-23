package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Case;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Due;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Given;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Reading;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Scan;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Treatment;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Upcoming;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.UpcomingKind;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Weight;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Location;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Region;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Side;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads for one animal's digital twin; every query is scoped by farm. */
@Repository
@RequiredArgsConstructor
public class CattleTwinRepository {
    private final JdbcTemplate jdbc;

    public record Base(UUID id, String code, String breed, Sex sex, LocalDate birthDate, Integer estimatedAgeMonths,
                       Instant createdAt, String status, UUID barnId, String barnName, String barnPurpose,
                       Integer slotNo, LocalDate entryDate, BigDecimal intakeWeightKg, String source) { }

    public Optional<Base> base(UUID farm, UUID id) {
        return jdbc.query("""
                SELECT c.id,c.code,c.breed,c.sex,c.birth_date,c.estimated_age_months,
                  c.created_at,c.status,c.barn_id,b.name barn_name,
                  b.purpose,c.slot_no,i.entry_date,i.initial_weight_kg,i.source
                FROM cattle c
                LEFT JOIN barns b ON b.farm_id=c.farm_id AND b.id=c.barn_id
                LEFT JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL
                """, (r, n) -> new Base(r.getObject("id", UUID.class), r.getString("code"), r.getString("breed"),
                Sex.valueOf(r.getString("sex")), r.getObject("birth_date", LocalDate.class),
                r.getObject("estimated_age_months", Integer.class), r.getTimestamp("created_at").toInstant(),
                r.getString("status"), r.getObject("barn_id", UUID.class), r.getString("barn_name"), r.getString("purpose"),
                r.getObject("slot_no", Integer.class), r.getObject("entry_date", LocalDate.class),
                r.getBigDecimal("initial_weight_kg"), r.getString("source")), farm, id).stream().findFirst();
    }

    public List<Reading> temperatures(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT temperature,observed_at FROM health_records
                WHERE farm_id=? AND cattle_id=? AND record_status='ACTIVE' AND temperature IS NOT NULL
                ORDER BY observed_at DESC,created_at DESC LIMIT ?
                """, (r, n) -> new Reading(r.getBigDecimal(1), r.getObject(2, LocalDateTime.class)), farm, cattle, limit);
    }

    /** Weigh-ins oldest first, the latest {@code limit} of them. */
    public List<Weight> weighIns(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT * FROM (SELECT measured_at,weight_kg FROM growth_records WHERE farm_id=? AND cattle_id=?
                  ORDER BY measured_at DESC LIMIT ?) w ORDER BY measured_at
                """, (r, n) -> new Weight(r.getObject(1, LocalDateTime.class), r.getBigDecimal(2)), farm, cattle, limit);
    }

    public int weighInCount(UUID farm, UUID cattle) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=? AND cattle_id=?",
                Integer.class, farm, cattle);
        return n == null ? 0 : n;
    }

    /**
     * Active (not voided) feed logged for the barn per day in [from, to].
     * A missing date has no logs; a null value means at least one log lacks kilograms, even in a mixed-unit day.
     */
    public Map<LocalDate, BigDecimal> barnFeed(UUID farm, UUID barn, LocalDate from, LocalDate to) {
        Map<LocalDate, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                SELECT fed_at::date d,
                  CASE WHEN count(quantity_kg)=count(*) THEN sum(quantity_kg) END kg
                FROM daily_feed_logs
                WHERE farm_id=? AND barn_id=? AND status='ACTIVE' AND fed_at>=? AND fed_at<?
                GROUP BY 1
                """, r -> {
            out.put(r.getObject("d", LocalDate.class), r.getBigDecimal("kg"));
        }, farm, barn, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        return out;
    }

    private static final String SCAN_COLUMNS = """
            SELECT d.id,d.predicted_label,d.disease_name,d.confidence,d.analyzed_at,p.note,
              coalesce(u.display_name,u.username) recorded_by,d.body_side,d.body_region,d.body_x,d.body_y
            FROM diagnosis_records d
            LEFT JOIN diagnosis_previews p ON p.farm_id=d.farm_id AND p.id=d.preview_id
            JOIN users u ON u.id=d.created_by
            """;

    /** Latest first. */
    public List<Scan> scans(UUID farm, UUID cattle, int limit) {
        return jdbc.query(SCAN_COLUMNS + " WHERE d.farm_id=? AND d.cattle_id=? AND d.review_state='ACCEPTED' ORDER BY d.analyzed_at DESC,d.id LIMIT ?",
                this::scan, farm, cattle, limit);
    }

    /** Other work done for the cow on a worker's own and accepted ("Việc khác"), latest first. */
    public List<com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Work> works(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT t.id, t.title, t.description, s.handed_in_at, coalesce(u.display_name,u.username)
                FROM work_task_targets g
                JOIN work_tasks t ON t.farm_id=g.farm_id AND t.id=g.work_task_id
                JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                LEFT JOIN users u ON u.id=s.handed_in_by
                WHERE g.farm_id=? AND g.cattle_id=? AND s.task_type='other' AND s.review_state='ACCEPTED'
                ORDER BY s.handed_in_at DESC, t.id LIMIT ?
                """, (r, n) -> new com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Work(
                r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getObject(4, LocalDateTime.class), r.getString(5)),
                farm, cattle, limit);
    }

    /** Every scan placed on the animal, latest first. */
    public List<Scan> locatedScans(UUID farm, UUID cattle) {
        return jdbc.query(SCAN_COLUMNS + " WHERE d.farm_id=? AND d.cattle_id=? AND d.review_state='ACCEPTED' AND d.body_side IS NOT NULL"
                + " ORDER BY d.analyzed_at DESC,d.id", this::scan, farm, cattle);
    }

    private Scan scan(ResultSet r, int n) throws SQLException {
        String side = r.getString("body_side");
        return new Scan(r.getObject("id", UUID.class), r.getString("predicted_label"), r.getString("disease_name"),
                r.getBigDecimal("confidence"), r.getTimestamp("analyzed_at").toInstant(), r.getString("note"),
                r.getString("recorded_by"), side == null ? null : new Location(Side.valueOf(side),
                Region.valueOf(r.getString("body_region")), r.getBigDecimal("body_x"), r.getBigDecimal("body_y")));
    }

    /** When the cow's latest report of a case still open was seen (none once it recovered or was found not sick). */
    public LocalDateTime lastCountedReport(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT max(h.observed_at) FROM health_records h
                WHERE h.farm_id=? AND h.cattle_id=? AND h.record_status='ACTIVE'
                  AND EXISTS (SELECT 1 FROM health_cases v WHERE v.farm_id=h.farm_id AND v.id=h.case_id AND v.status<>'CLOSED')
                """,
                (r, n) -> r.getObject(1, LocalDateTime.class), farm, cattle).getFirst();
    }

    /** Health records latest first, each with its treatments (oldest first). */
    public List<Case> cases(UUID farm, UUID cattle, int limit) {
        record Row(UUID id, LocalDateTime at, String symptoms, Severity severity, BigDecimal temperature,
                   String followUp, String note, String by) { }
        List<Row> rows = jdbc.query("""
                SELECT h.id,h.observed_at,h.symptoms,h.severity,h.temperature,h.follow_up,h.note,
                  coalesce(u.display_name,u.username) recorded_by
                FROM health_records h JOIN users u ON u.id=h.created_by
                WHERE h.farm_id=? AND h.cattle_id=? AND h.record_status='ACTIVE'
                ORDER BY h.observed_at DESC,h.created_at DESC LIMIT ?
                """, (r, n) -> new Row(r.getObject("id", UUID.class), r.getObject("observed_at", LocalDateTime.class),
                r.getString("symptoms"), Severity.valueOf(r.getString("severity")), r.getBigDecimal("temperature"),
                r.getString("follow_up"), r.getString("note"), r.getString("recorded_by")), farm, cattle, limit);
        if (rows.isEmpty()) return List.of();
        Map<UUID, List<Treatment>> treatments = new HashMap<>();
        jdbc.query("""
                SELECT health_record_id,coalesce(medication_name,condition_description) medication,dosage,started_at,
                  ended_at,result,cost_amount
                FROM treatment_records WHERE farm_id=? AND record_status='ACTIVE'
                  AND health_record_id = ANY(?::uuid[]) ORDER BY started_at
                """, r -> {
            treatments.computeIfAbsent(r.getObject("health_record_id", UUID.class), k -> new ArrayList<>())
                    .add(new Treatment(r.getString("medication"), r.getString("dosage"),
                            r.getObject("started_at", LocalDateTime.class), r.getObject("ended_at", LocalDateTime.class),
                            r.getString("result"), r.getBigDecimal("cost_amount")));
        }, farm, rows.stream().map(row -> row.id()).toArray(UUID[]::new));
        return rows.stream().map(x -> new Case(x.id(), x.at(), x.symptoms(), x.severity(), x.temperature(), x.followUp(),
                x.note(), x.by(), treatments.getOrDefault(x.id(), List.of()))).toList();
    }

    /** Doses the cow was given: vaccination records, and vaccine work naming it that the owner accepted (not skipped). */
    public List<Given> given(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT vaccine_name,vaccinated_at FROM vaccinations_given
                WHERE farm_id=? AND cattle_id=? ORDER BY vaccinated_at DESC NULLS LAST LIMIT ?
                """, (r, n) -> new Given(r.getString(1), r.getObject(2, LocalDateTime.class)), farm, cattle, limit);
    }

    /** Pending doses of live plans, overdue ones included, soonest first. */
    public List<Due> due(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT s.vaccine_name,s.scheduled_date FROM vaccination_targets t
                JOIN vaccination_schedules s ON s.farm_id=t.farm_id AND s.id=t.schedule_id
                WHERE t.farm_id=? AND t.cattle_id=? AND t.selected AND t.status='PENDING'
                  AND s.status IN ('PLANNED','IN_PROGRESS')
                ORDER BY s.scheduled_date LIMIT ?
                """, (r, n) -> new Due(r.getString(1), r.getObject(2, LocalDate.class)), farm, cattle, limit);
    }

    /** Planned care for the animal or its barn from {@code now}, and open sale plans it is in. */
    public List<Upcoming> upcoming(UUID farm, UUID cattle, UUID barn, LocalDateTime now, int limit) {
        List<Upcoming> out = new ArrayList<>(jdbc.query("""
                SELECT task_content,scheduled_at,priority FROM care_schedules
                WHERE farm_id=? AND (cattle_id=? OR (?::uuid IS NOT NULL AND barn_id=?::uuid))
                  AND status IN ('PLANNED','IN_PROGRESS') AND scheduled_at>=?
                ORDER BY scheduled_at LIMIT ?
                """, (r, n) -> new Upcoming(UpcomingKind.CARE, r.getString(1), r.getObject(2, LocalDateTime.class),
                r.getString(3), null), farm, cattle, barn, barn, now, limit));
        out.addAll(jdbc.query("""
                SELECT s.name,s.expected_sale_date,i.expected_weight_kg FROM sale_plan_items i
                JOIN sale_plans s ON s.farm_id=i.farm_id AND s.id=i.sale_plan_id
                WHERE i.farm_id=? AND i.cattle_id=? AND i.preparation_status IN ('PLANNED','READY')
                  AND s.status IN ('PLANNED','PARTIALLY_SOLD')
                ORDER BY s.expected_sale_date LIMIT ?
                """, (r, n) -> new Upcoming(UpcomingKind.SALE, r.getString(1),
                r.getObject(2, LocalDate.class).atStartOfDay(), null, r.getBigDecimal(3)), farm, cattle, limit));
        out.sort((a, b) -> a.at().compareTo(b.at()));
        return out.size() > limit ? out.subList(0, limit) : out;
    }
}
