package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccinationVerificationReadService {
    private final CattleCommandGuard guard;
    private final VaccinationVerificationQueryRepository verification;
    private final VaccinationSessionAccess access;
    private final VaccinationExecutionRepository sessions;
    @Transactional(readOnly=true) public Map<UUID,RecordVerification> forRecords(UUID farm,List<UUID> records) {
        UUID actor=guard.authorize(farm,false);
        valid(records!=null&&!records.isEmpty()&&records.size()<=50&&records.stream().noneMatch(Objects::isNull),"Supply 1..50 record IDs");
        var ids=records.stream().distinct().toList();
        var found=verification.forRecords(farm,ids);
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
