package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.VerificationStatus;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class VaccinationVerificationQueryRepository {
    private final JdbcTemplate jdbc;
    public List<RecordVerification> forRecords(UUID farm,List<UUID> ids) {
        var args=new ArrayList<Object>();args.add(farm);args.addAll(ids);
        return jdbc.query("""
                SELECT r.id,r.execution_session_id,CASE WHEN r.record_status='VOIDED' THEN 'DISPUTED'
                WHEN s.status='CANCELLED' THEN 'PENDING_REVIEW'
                WHEN c.record_id IS NOT NULL AND c.review_required=false THEN 'NOT_REQUIRED'
                WHEN d.outcome='CONFIRMED' THEN 'VERIFIED' WHEN d.outcome='DISPUTED' THEN 'DISPUTED'
                WHEN r.execution_session_id IS NOT NULL THEN 'PENDING_REVIEW'
                WHEN r.created_at<a.activated_at THEN 'LEGACY_UNVERIFIED' ELSE 'NOT_REQUIRED' END AS verification_status
                FROM vaccination_records r CROSS JOIN vaccination_verification_activation a
                LEFT JOIN vaccination_execution_sessions s ON s.farm_id=r.farm_id AND s.id=r.execution_session_id
                LEFT JOIN vaccination_review_cohort_records c ON c.farm_id=r.farm_id AND c.record_id=r.id
                  AND c.session_id=r.execution_session_id AND c.cohort_version=(SELECT max(v.cohort_version)
                    FROM vaccination_review_cohorts v WHERE v.farm_id=r.farm_id AND v.session_id=r.execution_session_id)
                LEFT JOIN LATERAL(SELECT v.outcome FROM vaccination_review_decisions v WHERE v.farm_id=c.farm_id AND v.session_id=c.session_id
                  AND v.record_id=c.record_id AND v.review_input_version=c.review_input_version ORDER BY v.session_version DESC LIMIT 1) d ON true
                WHERE r.farm_id=? AND r.id IN (
                """+String.join(",",Collections.nCopies(ids.size(),"?"))+")",
                (row,index)->new RecordVerification(row.getObject("id",UUID.class),row.getObject("execution_session_id",UUID.class),
                        VerificationStatus.valueOf(row.getString("verification_status"))),args.toArray());
    }
}
