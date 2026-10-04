package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.VerificationStatus;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccinationVerificationReadService {
    private final CattleCommandGuard guard;
    private final JdbcTemplate jdbc;
    private final VaccinationSessionAccess access;
    private final VaccinationExecutionRepository sessions;
    @Transactional(readOnly=true) public Map<UUID,RecordVerification> forRecords(UUID farm,List<UUID> records) {
        UUID actor=guard.authorize(farm,false);
        valid(records!=null&&!records.isEmpty()&&records.size()<=50&&records.stream().noneMatch(Objects::isNull),"Supply 1..50 record IDs");
        var ids=records.stream().distinct().toList();
        var args=new ArrayList<Object>();args.add(farm);args.addAll(ids);
        var found=jdbc.query("""
                SELECT r.id,r.execution_session_id,CASE WHEN s.status='CANCELLED' THEN 'PENDING_REVIEW'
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
        if(found.size()!=ids.size())throw new OperationsNotFoundException();
        boolean owner=access.owner();var authorized=new HashSet<UUID>();
        for(var row:found){
            if(row.sessionId()==null){if(!owner)throw new AppException(ErrorCode.FORBIDDEN);continue;}
            if(authorized.add(row.sessionId())){
                if(!owner&&!access.reviewer(farm,row.sessionId(),actor))throw new AppException(ErrorCode.FORBIDDEN);
                access.require(sessions.get(farm,row.sessionId(),false));
            }
        }
        var byId=new LinkedHashMap<UUID,RecordVerification>();found.forEach(row->byId.put(row.recordId(),row));
        var ordered=new LinkedHashMap<UUID,RecordVerification>();ids.forEach(id->ordered.put(id,byId.get(id)));
        return ordered;
    }
}
