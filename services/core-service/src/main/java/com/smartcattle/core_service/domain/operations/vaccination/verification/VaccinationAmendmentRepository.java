package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class VaccinationAmendmentRepository {
    private final JdbcTemplate jdbc;
    public void requireLate(UUID farm,UUID session,UUID record) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM vaccination_execution_record_links l
                 JOIN vaccination_records r ON r.farm_id=l.farm_id AND r.id=l.record_id
                 WHERE l.farm_id=? AND l.session_id=? AND l.record_id=? AND l.association_kind='LATE' AND r.record_status='ACTIVE')
                """,Boolean.class,farm,session,record)))
            throw new OperationsNotFoundException();
    }
    public void freeze(UUID farm,SessionView session,UUID actor,long previous,Set<UUID> added,Set<UUID> changed,Set<UUID> extended,Set<UUID> selected) {
        long version=session.version()+1;
        jdbc.update("""
                INSERT INTO vaccination_review_cohorts(farm_id,session_id,cohort_version,product_code,dose_definition,evidence_mode,sample_percent,created_by,material_snapshot)
                SELECT ?,?,?,?,?,?,?,?,coalesce(jsonb_agg(to_jsonb(l)||jsonb_build_object('movements',
                  (SELECT coalesce(jsonb_agg(to_jsonb(m) ORDER BY m.session_version,m.id),'[]'::jsonb) FROM vaccine_material_movements m
                   WHERE m.farm_id=l.farm_id AND m.session_id=l.session_id AND m.lot_id=l.lot_id))),'[]'::jsonb)
                FROM vaccine_session_lots l WHERE l.farm_id=? AND l.session_id=?
                """,farm,session.id(),version,session.productCode(),session.doseDefinition(),session.policy().mode().name(),session.policy().samplePercent(),actor,farm,session.id());
        var prior=jdbc.queryForList("""
                SELECT c.record_id FROM vaccination_review_cohort_records c
                 JOIN vaccination_records r ON r.farm_id=c.farm_id AND r.id=c.record_id
                WHERE c.farm_id=? AND c.session_id=? AND c.cohort_version=? AND r.record_status='ACTIVE'
                """,UUID.class,farm,session.id(),previous);
        for(UUID record:prior){
            if(changed.contains(record)){
                insertRecord(farm,session,version,record,true);
                continue;
            }
            jdbc.update("""
                    INSERT INTO vaccination_review_cohort_records(farm_id,session_id,cohort_version,record_id,cattle_id,performed_by,review_required,review_input_version,allocations)
                    SELECT farm_id,session_id,?,record_id,cattle_id,performed_by,review_required OR ?,
                     review_input_version,allocations
                    FROM vaccination_review_cohort_records WHERE farm_id=? AND session_id=? AND cohort_version=? AND record_id=?
                    """,version,extended.contains(record),farm,session.id(),previous,record);
        }
        for(UUID record:added){
            insertRecord(farm,session,version,record,selected.contains(record)||session.policy().mode()==EvidenceMode.DUAL_CONFIRMATION||extended.contains(record));
            if(selected.contains(record))jdbc.update("INSERT INTO vaccination_review_samples(id,farm_id,session_id,cohort_version,record_id,cattle_id) SELECT ?,farm_id,session_id,cohort_version,record_id,cattle_id FROM vaccination_review_cohort_records WHERE farm_id=? AND session_id=? AND cohort_version=? AND record_id=?",
                    UUID.randomUUID(),farm,session.id(),version,record);
        }
    }
    private void insertRecord(UUID farm,SessionView session,long version,UUID record,boolean required) {
        jdbc.update("""
                INSERT INTO vaccination_review_cohort_records(farm_id,session_id,cohort_version,record_id,cattle_id,performed_by,review_required,review_input_version,allocations)
                SELECT ?,?,?,r.id,r.cattle_id,r.created_by,(? OR r.record_version>0),?,
                 (SELECT jsonb_agg(jsonb_build_object('allocationId',a.id,'lotId',a.lot_id,'quantity',a.quantity,'unit',l.unit,
                  'productCode',l.product_code,'doseDefinition',l.dose_definition) ORDER BY a.lot_id,a.id)
                  FROM vaccine_record_allocations a JOIN vaccine_session_lots l ON l.farm_id=a.farm_id AND l.session_id=a.session_id AND l.lot_id=a.lot_id
                  WHERE a.farm_id=r.farm_id AND a.session_id=? AND a.record_id=r.id AND a.direction=1
                   AND NOT EXISTS(SELECT 1 FROM vaccine_record_allocations reversal WHERE reversal.reverses_id=a.id))
                FROM vaccination_records r WHERE r.farm_id=? AND r.id=? AND r.execution_session_id=? AND r.record_status='ACTIVE'
                """,farm,session.id(),version,required,version,session.id(),farm,record,session.id());
    }
}
