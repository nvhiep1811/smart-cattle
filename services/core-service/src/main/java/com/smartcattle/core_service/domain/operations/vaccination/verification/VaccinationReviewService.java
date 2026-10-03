package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.DesignateReviewer;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Resolve;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ResolutionKind;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Review;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewOutcome;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CohortRecordView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewerView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Service
@RequiredArgsConstructor
public class VaccinationReviewService {
    private final CattleCommandGuard guard;
    private final VaccinationSessionAccess access;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationDecisionRepository repository;
    private final VaccineReconciliationRepository materials;
    private final VaccinationEvidenceRepository evidence;
    private final OperationsPolicy policy;
    private final VaccinationVerificationNotificationPublisher notifications;

    @Transactional public SessionView designate(UUID farm,UUID session,String key,DesignateReviewer request) {
        ownerPurpose(farm,session);
        return guard.execute(farm,true,"POST",route(session,"reviewers"),key,request,SessionView.class,()->{
            var row=version(farm,session,request.expectedVersion());
            available(row.status()!=SessionStatus.CANCELLED,"Cancelled session cannot change reviewer");
            UUID actor=access.require(row);if(!access.owner())throw new AppException(ErrorCode.FORBIDDEN);
            repository.designate(farm,row,request.membershipId(),actor,request.reason());
            return repository.advance(farm,row,actor,row.status(),"REVIEWER_DESIGNATED",null,request.reason());
        });
    }
    @Transactional public SessionView review(UUID farm,UUID session,String key,Review request) {
        // Live purpose authorization precedes receipt replay; revoked grants cannot replay private responses.
        guard.lock(farm,false);var authorized=sessions.get(farm,session,true);UUID actor=reviewer(authorized);
        if(!access.independent(farm,request.recordId(),actor))throw new AppException(ErrorCode.FORBIDDEN,"Review requires an independent actor");
        return guard.execute(farm,false,"POST",route(session,"reviews"),key,request,SessionView.class,()->{
            var row=version(farm,session,request.expectedVersion());
            available(row.status()==SessionStatus.SUBMITTED||row.status()==SessionStatus.UNDER_REVIEW||row.status()==SessionStatus.DISPUTED,"Session is not open for review");
            policy.actual(request.observedAt());
            var record=repository.records(farm,session).stream().filter(r->r.id().equals(request.recordId())).findFirst().orElseThrow(OperationsNotFoundException::new);
            available(record.required(),"Review must refer to the required cohort; extend it by amendment first");
            repository.review(farm,row,actor,request,record);
            var status=repository.records(farm,session).stream().anyMatch(r->"DISPUTED".equals(r.outcome()))?SessionStatus.DISPUTED:SessionStatus.UNDER_REVIEW;
            var result=repository.advance(farm,row,actor,status,"REVIEW",request.recordId(),request.note());
            if(request.outcome()!=ReviewOutcome.CONFIRMED)notifications.publish(farm,session,result.version(),request.outcome()==ReviewOutcome.DISPUTED?"DISPUTE":"REVIEW_NEEDED");
            return result;
        });
    }
    @Transactional public SessionView resolve(UUID farm,UUID session,String key,Resolve request) {
        ownerPurpose(farm,session);
        return guard.execute(farm,true,"POST",route(session,"resolutions"),key,request,SessionView.class,()->{
            var row=version(farm,session,request.expectedVersion());UUID actor=access.require(row);
            if(!access.owner())throw new AppException(ErrorCode.FORBIDDEN);
            available(row.status()!=SessionStatus.CANCELLED,"Session is cancelled");
            SessionStatus status;
            if(request.kind()==ResolutionKind.ACCEPT){
                available(row.status()==SessionStatus.SUBMITTED||row.status()==SessionStatus.UNDER_REVIEW||row.status()==SessionStatus.DISPUTED,"Session is not awaiting acceptance");
                var records=repository.records(farm,session);available(!records.isEmpty(),"Empty cohort cannot be accepted");
                available(records.stream().allMatch(r->!r.required()||"CONFIRMED".equals(r.outcome())),"Every required independent review must be confirmed");
                available(row.policy().mode()==EvidenceMode.BASIC||evidence.photoComplete(farm,session),"Required evidence is incomplete");
                balanced(farm,session);available(repository.materialsConfirmed(farm,session),"Material declarations require independent confirmation");
                status=SessionStatus.ACCEPTED;
            }else if(request.kind()==ResolutionKind.CANCEL){
                balanced(farm,session);available(repository.materialsConfirmed(farm,session),"Material declarations require independent confirmation");status=SessionStatus.CANCELLED;
            }else{
                available(repository.cohort(farm,session)!=null,"Dispute requires a submitted cohort");status=SessionStatus.DISPUTED;
            }
            repository.resolution(farm,row,actor,request.kind().name(),request.reason());
            var result=repository.advance(farm,row,actor,status,"RESOLUTION_"+request.kind(),null,request.reason());
            if(status==SessionStatus.DISPUTED)notifications.publish(farm,session,result.version(),"DISPUTE");
            return result;
        });
    }
    @Transactional(readOnly=true) public PageResponse<ReviewView> history(UUID farm,UUID session,int page,int size) {
        guard.authorize(farm,false);
        reviewer(sessions.get(farm,session,false));return repository.history(farm,session,page,size);
    }
    @Transactional(readOnly=true) public ReviewerView designation(UUID farm,UUID session) {
        guard.authorize(farm,false);reviewer(sessions.get(farm,session,false));return repository.reviewer(farm,session);
    }
    @Transactional(readOnly=true) public PageResponse<CohortRecordView> cohortRecords(UUID farm,UUID session,int page,int size) {
        guard.authorize(farm,false);UUID actor=reviewer(sessions.get(farm,session,false));
        return repository.cohortRecords(farm,session,actor,access.owner(),page,size);
    }
    private UUID reviewer(SessionView session) {
        UUID actor=guard.authorize(session.farmId(),false);
        if(!access.owner()&&!access.reviewer(session.farmId(),session.id(),actor))throw new AppException(ErrorCode.FORBIDDEN);
        access.require(session);
        return actor;
    }
    private void ownerPurpose(UUID farm,UUID session) {
        guard.lock(farm,true);
        access.require(sessions.get(farm,session,true));
        if(!access.owner())throw new AppException(ErrorCode.FORBIDDEN);
    }
    private SessionView version(UUID farm,UUID session,long expected) {
        var row=sessions.get(farm,session,true);available(row.version()==expected,"Session version changed");return row;
    }
    private void balanced(UUID farm,UUID session) {
        available(materials.reconcile(farm,session).stream().allMatch(l->l.difference().signum()==0),"Every lot must reconcile exactly");
    }
    private static String route(UUID session,String action) {return "/vaccination-execution-sessions/"+session+"/"+action;}
}
