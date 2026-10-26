package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Amendment;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccinationAmendmentService {
    private final FarmCommandGuard guard;
    private final VaccinationSessionAccess access;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationDecisionRepository decisions;
    private final VaccinationAmendmentRepository repository;
    private final VaccineReconciliationService materials;
    private final VaccinationSamplingPolicy sampling;
    private final VaccinationVerificationNotificationPublisher notifications;
    private final SecureRandom random=new SecureRandom();
    @Transactional public SessionView amend(UUID farm,UUID session,String key,Amendment request) {
        guard.lock(farm,true);access.require(sessions.get(farm,session,true));
        if(!access.owner())throw new AppException(ErrorCode.FORBIDDEN);
        return guard.execute(farm,true,"POST","/vaccination-execution-sessions/"+session+"/amendments",key,request,SessionView.class,()->{
            var row=sessions.get(farm,session,true);UUID actor=access.require(row);if(!access.owner())throw new AppException(ErrorCode.FORBIDDEN);
            available(row.version()==request.expectedVersion(),"Session version changed");
            Long previous=decisions.cohort(farm,session);
            if(previous==null)throw new AppException(ErrorCode.CONFLICT,"Amendment requires a non-cancelled frozen cohort");
            available(row.status()!=SessionStatus.CANCELLED,"Amendment requires a non-cancelled frozen cohort");
            var added=unique(request.lateRecordIds());var extended=unique(request.extendedReviewRecordIds());
            var prior=new HashSet<>(decisions.records(farm,session).stream().map(record -> record.id()).toList());
            for(UUID id:added){valid(!prior.contains(id),"Late record is already in the cohort");repository.requireLate(farm,session,id);}
            var allowed=new HashSet<>(prior);allowed.addAll(added);
            valid(allowed.containsAll(extended),"Extended review must belong to the amended cohort");
            var changed=new HashSet<UUID>();
            for(var allocation:request.allocationChanges())valid(allocation!=null&&allowed.contains(allocation.recordId())&&changed.add(allocation.recordId()),"Allocation changes require unique amended cohort records");
            valid(changed.containsAll(added),"Every added late record requires an allocation");
            valid(!added.isEmpty()||!changed.isEmpty()||!extended.isEmpty()||request.movementChanges()!=null&&!request.movementChanges().isEmpty(),"An amendment must contain a change");
            materials.amendMaterials(farm,row,request);
            var selected=new HashSet<>(sampling.select(added.stream().sorted().toList(),row.policy().samplePercent(),random));
            repository.freeze(farm,row,actor,previous,added,changed,extended,selected);
            decisions.resolution(farm,row,actor,"AMEND",request.reason());
            var result=decisions.advance(farm,row,actor,SessionStatus.SUBMITTED,"AMEND",null,request.reason());
            notifications.publish(farm,session,result.version(),"REVIEW_NEEDED");return result;
        });
    }
    private static Set<UUID> unique(List<UUID> ids) {
        if(ids==null)throw new AppException(ErrorCode.INVALID_INPUT,"Supply a bounded list of record IDs");
        valid(ids.size()<=50&&ids.stream().noneMatch(Objects::isNull),"Supply a bounded list of record IDs");
        var values=new HashSet<>(ids);valid(values.size()==ids.size(),"Duplicate record IDs are not allowed");return values;
    }
}
