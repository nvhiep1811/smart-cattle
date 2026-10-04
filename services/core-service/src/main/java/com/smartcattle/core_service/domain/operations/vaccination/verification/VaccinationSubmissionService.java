package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SampleView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Submit;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Service
@RequiredArgsConstructor
public class VaccinationSubmissionService {
    private final CattleCommandGuard guard;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationReviewRepository repository;
    private final VaccineReconciliationRepository materials;
    private final VaccinationSamplingPolicy sampling;
    private final VaccinationEvidenceRepository evidence;
    private final VaccinationSessionAccess access;
    private final VaccinationVerificationNotificationPublisher notifications;
    private final SecureRandom random=new SecureRandom();
    @Transactional public SessionView submit(UUID farm, UUID session, String key, Submit request) {
        guard.lock(farm,true);access.requireOwner(farm);
        return guard.execute(farm,true,"POST","/vaccination-execution-sessions/"+session+"/submissions",key,request,SessionView.class,()->{
            var row=sessions.get(farm,session,true);
            available(row.version()==request.expectedVersion(),"Session version changed");
            available(row.status()==SessionStatus.OPEN,"Only open sessions may be submitted");
            available(row.policy().mode()==EvidenceMode.BASIC || evidence.photoComplete(farm,session),"Required vial and cattle evidence is incomplete");
            var records=repository.currentRecords(farm,session);
            available(!records.isEmpty(),"A session without actual records cannot be submitted");
            available(records.stream().allMatch(VaccinationReviewRepository.CurrentRecord::allocated),"Every actual record requires a structured dose allocation");
            var lines=materials.reconcile(farm,session);
            available(!lines.isEmpty()&&lines.stream().allMatch(line->line.difference().signum()==0),"Every lot must reconcile exactly before submission");
            var selected=sampling.select(records.stream().map(VaccinationReviewRepository.CurrentRecord::id).toList(),row.policy().samplePercent(),random);
            UUID actor=guard.authorize(farm,true);
            repository.freeze(farm,row,actor,records,new HashSet<>(selected));
            sessions.event(farm,session,actor,row.version()+1,"SUBMIT",null,null);
            notifications.publish(farm,session,row.version()+1,"REVIEW_NEEDED");
            return sessions.get(farm,session,false);
        });
    }
    @Transactional(readOnly=true) public List<SampleView> samples(UUID farm, UUID session) {
        guard.authorize(farm,false);var row=sessions.get(farm,session,false);
        if(!access.owner()&&!access.reviewer(farm,session,guard.authorize(farm,false)))
            throw new AppException(ErrorCode.FORBIDDEN);
        access.require(row);return repository.samples(farm,session);
    }
}
