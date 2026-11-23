package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SampleView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository
@RequiredArgsConstructor
public class VaccinationReviewRepository {
    private final JdbcTemplate jdbc;
    public record CurrentRecord(UUID id, UUID cattleId, UUID performedBy, boolean allocated) {}
    public List<CurrentRecord> currentRecords(UUID farm, UUID session) {
        return jdbc.query("""
                SELECT r.id,r.cattle_id,r.created_by,EXISTS(SELECT 1 FROM vaccine_record_allocations a
                  WHERE a.farm_id=r.farm_id AND a.session_id=l.session_id AND a.record_id=r.id AND a.direction=1
                    AND NOT EXISTS(SELECT 1 FROM vaccine_record_allocations reversal WHERE reversal.reverses_id=a.id)) AS allocated
                FROM vaccination_execution_record_links l JOIN vaccination_records r ON r.farm_id=l.farm_id AND r.id=l.record_id
                WHERE l.farm_id=? AND l.session_id=? AND l.association_kind='CURRENT' AND r.record_status='ACTIVE' ORDER BY r.id
                """,(row,index)->new CurrentRecord(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getObject(3,UUID.class),row.getBoolean(4)),farm,session);
    }
    public void freeze(UUID farm, SessionView session, UUID actor, List<CurrentRecord> records, Set<UUID> selected) {
        long version=session.version()+1;
        jdbc.update("""
                INSERT INTO vaccination_review_cohorts(farm_id,session_id,cohort_version,product_code,dose_definition,
                  evidence_mode,sample_percent,created_by,material_snapshot)
                SELECT ?,?,?,?,?,?,?,?,coalesce(jsonb_agg(to_jsonb(l) || jsonb_build_object('movements',
                  (SELECT coalesce(jsonb_agg(to_jsonb(m) ORDER BY m.session_version,m.id),'[]'::jsonb)
                   FROM vaccine_material_movements m WHERE m.farm_id=l.farm_id AND m.session_id=l.session_id AND m.lot_id=l.lot_id))),
                  '[]'::jsonb) FROM vaccine_session_lots l WHERE l.farm_id=? AND l.session_id=?
                """,farm,session.id(),version,session.productCode(),session.doseDefinition(),session.policy().mode().name(),
                session.policy().samplePercent(),actor,farm,session.id());
        for(var record:records){
            boolean required=selected.contains(record.id())||session.policy().mode()==EvidenceMode.DUAL_CONFIRMATION;
            jdbc.update("""
                    INSERT INTO vaccination_review_cohort_records(farm_id,session_id,cohort_version,record_id,cattle_id,performed_by,review_required,review_input_version,allocations)
                    SELECT ?,?,?,?,?,?,(? OR EXISTS(SELECT 1 FROM vaccination_records r
                      WHERE r.farm_id=? AND r.id=? AND r.record_version>0)),?,jsonb_agg(jsonb_build_object('allocationId',a.id,'lotId',a.lot_id,'quantity',a.quantity,
                      'unit',l.unit,'productCode',l.product_code,'doseDefinition',l.dose_definition) ORDER BY a.lot_id,a.id)
                    FROM vaccine_record_allocations a JOIN vaccine_session_lots l ON l.farm_id=a.farm_id AND l.session_id=a.session_id AND l.lot_id=a.lot_id
                    WHERE a.farm_id=? AND a.session_id=? AND a.record_id=? AND a.direction=1
                      AND NOT EXISTS(SELECT 1 FROM vaccine_record_allocations reversal WHERE reversal.reverses_id=a.id)
                    """,farm,session.id(),version,record.id(),record.cattleId(),record.performedBy(),required,farm,record.id(),version,farm,session.id(),record.id());
            if(selected.contains(record.id()))jdbc.update("INSERT INTO vaccination_review_samples(id,farm_id,session_id,cohort_version,record_id,cattle_id) VALUES (?,?,?,?,?,?)",
                    UUID.randomUUID(),farm,session.id(),version,record.id(),record.cattleId());
        }
        available(jdbc.update("UPDATE vaccination_execution_sessions SET status='SUBMITTED',version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=? AND version=? AND status='OPEN'",
                farm,session.id(),session.version())==1,"Session version changed");
    }
    public List<SampleView> samples(UUID farm, UUID session) {
        return jdbc.query("""
                SELECT DISTINCT ON(s.record_id) s.id,s.record_id,s.cattle_id FROM vaccination_review_samples s
                JOIN vaccination_review_cohort_records c ON c.farm_id=s.farm_id AND c.session_id=s.session_id AND c.record_id=s.record_id
                WHERE s.farm_id=? AND s.session_id=?
                  AND c.cohort_version=(SELECT max(cohort_version) FROM vaccination_review_cohorts WHERE farm_id=? AND session_id=?)
                ORDER BY s.record_id,s.cohort_version
                """,(row,index)->new SampleView(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getObject(3,UUID.class)),farm,session,farm,session);
    }
}
