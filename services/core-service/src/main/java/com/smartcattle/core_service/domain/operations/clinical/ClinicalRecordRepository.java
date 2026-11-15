package com.smartcattle.core_service.domain.operations.clinical;

import com.fasterxml.jackson.core.JsonProcessingException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.Change;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ClinicalRecordRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final JsonMapper wire;
    private final OperationsRepository operations;
    public record State(String status, long version) { }

    public State lock(ClinicalRecordKind kind, UUID farm, UUID id) {
        return jdbc.query("SELECT record_status,record_version FROM " + kind.auditType().sql + " WHERE farm_id=? AND id=? FOR UPDATE",
                (row, index) -> new State(row.getString(1), row.getLong(2)), farm, id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    public boolean finishChange(ClinicalRecordKind kind, UUID farm, UUID id, long version, boolean voided) {
        return jdbc.update("UPDATE " + kind.auditType().sql
                + " SET record_status=?,record_version=record_version+1,updated_at=clock_timestamp()"
                + " WHERE farm_id=? AND id=? AND record_version=? AND record_status='ACTIVE'",
                voided ? "VOIDED" : "ACTIVE", farm, id, version) == 1;
    }

    public void correctCare(UUID farm, UUID id, ClinicalRecordDtos.CareValues values) {
        jdbc.update("UPDATE care_records SET content=?,result=?,note=? WHERE farm_id=? AND id=?",
                values.content(), values.result(), values.note(), farm, id);
    }

    public void correctHealth(UUID farm, UUID id, ClinicalRecordDtos.HealthValues values) {
        jdbc.update("UPDATE health_records SET symptoms=?,temperature=?,severity=?,follow_up=?,note=? WHERE farm_id=? AND id=?",
                values.symptoms(), values.temperature(), values.severity().name(), values.followUp(), values.note(), farm, id);
    }

    public void correctTreatment(UUID farm, UUID id, ClinicalRecordDtos.TreatmentValues values, LocalDateTime endedAt, BigDecimal cost) {
        jdbc.update("""
                UPDATE treatment_records SET condition_description=?,dosage=?,ended_at=?,result=?,quantity_used=?,unit_price=?,cost_amount=?
                WHERE farm_id=? AND id=?
                """, values.conditionDescription(), values.dosage(), endedAt, values.result(), values.quantityUsed(), values.unitPrice(), cost, farm, id);
    }

    public void correctVaccination(UUID farm, UUID id, ClinicalRecordDtos.VaccinationValues values) {
        jdbc.update("UPDATE vaccination_records SET dosage=?,vaccine_lot=?,reaction=?,note=? WHERE farm_id=? AND id=?",
                values.dosage(), values.vaccineLot(), values.reaction(), values.note(), farm, id);
    }

    public boolean hasActiveTreatment(UUID farm, UUID healthRecord) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM treatment_records WHERE farm_id=? AND health_record_id=? AND record_status='ACTIVE')
                """, Boolean.class, farm, healthRecord));
    }

    public boolean treatmentCattleSold(UUID farm, UUID treatmentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM treatment_records t
                    JOIN cattle c ON c.farm_id=t.farm_id AND c.id=t.cattle_id
                    WHERE t.farm_id=? AND t.id=?
                      AND (c.status='SOLD' OR EXISTS(SELECT 1 FROM cattle_sale_items s WHERE s.farm_id=t.farm_id AND s.cattle_id=t.cattle_id))
                )
                """, Boolean.class, farm, treatmentId));
    }

    public boolean treatmentHasWithdrawalRisk(UUID farm, UUID treatmentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM treatment_records
                    WHERE farm_id=? AND id=? AND medication_id IS NOT NULL
                      AND (withdrawal_period_days IS NULL OR withdrawal_period_days > 0)
                )
                """, Boolean.class, farm, treatmentId));
    }

    public TreatmentRecord lockTreatment(UUID farm, UUID id) {
        var rows = jdbc.query("SELECT id FROM treatment_records WHERE farm_id=? AND id=? FOR UPDATE",
                (row, index) -> row.getObject(1, UUID.class), farm, id);
        if (rows.isEmpty()) throw new OperationsNotFoundException();
        return operations.getTreatmentRecord(farm, id);
    }

    public boolean completeTreatment(UUID farm, UUID id, long version, LocalDateTime endedAt, String result) {
        return jdbc.update("""
                UPDATE treatment_records SET ended_at=?,result=?,record_version=record_version+1,updated_at=clock_timestamp()
                WHERE farm_id=? AND id=? AND record_version=? AND record_status='ACTIVE' AND ended_at IS NULL
                """, endedAt, result, farm, id, version) == 1;
    }

    public void appendTreatmentChange(UUID farm, UUID actor, String reason, TreatmentRecord before, TreatmentRecord after) {
        appendChange(farm, ClinicalRecordKind.TREATMENT, before.id(), actor, "COMPLETE", reason,
                before.recordVersion(), before, after);
    }

    public void appendChange(UUID farm, ClinicalRecordKind kind, UUID id, UUID actor, String operation,
            String reason, long version, Object before, Object after) {
        try {
            jdbc.update("""
                    INSERT INTO clinical_record_changes(id,farm_id,record_type,record_id,operation,before_version,after_version,
                        before_snapshot,after_snapshot,reason,actor_id)
                    VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?)
                    """, UUID.randomUUID(), farm, kind.name(), id, operation, version, version+1,
                    json.writeValueAsString(before), json.writeValueAsString(after), reason, actor);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode clinical history", exception);
        }
    }

    public PageResponse<Change> treatmentChanges(UUID farm, UUID id, int page, int size) {
        return changes(farm, ClinicalRecordKind.TREATMENT, id, page, size);
    }

    public PageResponse<Change> changes(UUID farm, ClinicalRecordKind kind, UUID id, int page, int size) {
        PageResponse.validate(page, size);
        long total = jdbc.queryForObject("""
                SELECT count(*) FROM clinical_record_changes WHERE farm_id=? AND record_type=? AND record_id=?
                """, Long.class, farm, kind.name(), id);
        var rows = jdbc.query("""
                SELECT * FROM clinical_record_changes WHERE farm_id=? AND record_type=? AND record_id=?
                ORDER BY after_version DESC LIMIT ? OFFSET ?
                """, (row, index) -> new Change(row.getObject("id", UUID.class), id, row.getString("record_type"),
                row.getString("operation"), row.getLong("before_version"), row.getLong("after_version"),
                snapshot(row.getString("before_snapshot")), snapshot(row.getString("after_snapshot")),
                row.getString("reason"), row.getObject("actor_id", UUID.class), row.getTimestamp("recorded_at").toInstant()),
                farm, kind.name(), id, size, (long) page * size);
        return PageResponse.of(rows, page, size, total);
    }

    private JsonNode snapshot(String value) {
        return wire.readTree(value);
    }
}
