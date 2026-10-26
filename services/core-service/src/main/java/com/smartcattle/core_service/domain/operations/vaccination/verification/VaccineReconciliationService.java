package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Allocate;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Amendment;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ConfirmMovement;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.LotView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Movement;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.MovementKind;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.MovementView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReconciliationLine;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Unit;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccineReconciliationService {
    private static final BigDecimal MAX_QUANTITY=new BigDecimal("999999999999.999999");
    private final FarmCommandGuard guard;
    private final OperationsPolicy policy;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationExecutionService execution;
    private final VaccineLotRepository lots;
    private final VaccineReconciliationRepository repository;
    private final VaccinationSessionAccess access;

    @Transactional public SessionView move(UUID farm, UUID session, String key, Movement request) {
        guard.lock(farm,false);var authorized=sessions.get(farm,session,true);access.require(authorized);
        MovementKind effective=request.kind()==MovementKind.COMPENSATION?repository.movement(farm,session,request.compensatesId()).kind():request.kind();
        if(effective==MovementKind.ISSUE||effective==MovementKind.RETURN_USABLE)access.requireOwner(farm);
        else access.requirePerformer(authorized);
        return guard.execute(farm,false,"POST",route(session,"movements"),key,request,SessionView.class,()->{
            var row=open(farm,session,request.expectedVersion());
            declareMovement(farm,row,request);
            ensureNonNegative(farm,session);
            return repository.advance(farm,row,guard.authorize(farm,false),"MATERIAL_MOVEMENT",null,request.reason());
        });
    }
    private void declareMovement(UUID farm,SessionView row,Movement request) {
            UUID session=row.id();
            valid(request.lotId()!=null&&request.kind()!=null,"Lot and movement kind are required");
            quantity(request.quantity());policy.actual(request.occurredAt());reason(request.reason(),false);
            valid((request.kind()==MovementKind.COMPENSATION)==(request.compensatesId()!=null),"Only a compensation references an earlier movement");
            MovementKind effective=request.kind();
            if(effective==MovementKind.COMPENSATION){
                reason(request.reason(),true);
                var original=repository.movement(farm,session,request.compensatesId());
                valid(original.lotId().equals(request.lotId())&&original.kind()!=MovementKind.COMPENSATION,"Compensation must reference the same lot and an original movement");
                available(request.quantity().compareTo(original.quantity().subtract(repository.compensated(farm,session,original.id())))<=0,"Compensation exceeds the remaining original quantity");
                effective=original.kind();
            }
            if(effective==MovementKind.ISSUE||effective==MovementKind.RETURN_USABLE)guard.authorize(farm,true);
            else{policy.executor(row.assignedMembershipId());reason(request.reason(),true);}
            var snapshot=repository.snapshot(farm,session,request.lotId());
            if(snapshot.isEmpty()){
                var lot=lots.get(farm,request.lotId());
                valid(lot.productCode().equals(row.productCode()),"Lot product must match the session");
                available(request.kind()==MovementKind.ISSUE,"Lot must first be issued to this session");
                repository.snapshot(farm,row,lot);
            }else valid(snapshot.get().productCode().equals(row.productCode()),"Lot snapshot must match session product");
            repository.movement(farm,row,guard.authorize(farm,false),request);
    }
    @Transactional public SessionView allocate(UUID farm, UUID session, String key, Allocate request) {
        guard.lock(farm,false);access.requirePerformer(sessions.get(farm,session,true));
        return guard.execute(farm,false,"POST",route(session,"allocations"),key,request,SessionView.class,()->{
            var row=open(farm,session,request.expectedVersion());policy.executor(row.assignedMembershipId());
            valid(request.recordId()!=null&&request.allocations()!=null&&request.allocations().size()<=50,"Record and bounded allocation list are required");
            reason(request.reason(),!repository.liveAllocations(farm,session,request.recordId()).isEmpty());
            repository.currentRecord(farm,session,request.recordId());
            declareAllocation(farm,row,request);
            ensureNonNegative(farm,session);
            return repository.advance(farm,row,guard.authorize(farm,false),"DOSE_ALLOCATION",request.recordId(),request.reason());
        });
    }
    private void declareAllocation(UUID farm,SessionView row,Allocate request) {
            UUID session=row.id();
            var ids=new HashSet<UUID>();Unit unit=null;
            for(var allocation:request.allocations()){
                if(allocation==null)throw new AppException(ErrorCode.INVALID_INPUT,"Allocation lots must be non-null and unique");
                valid(allocation.lotId()!=null&&ids.add(allocation.lotId()),"Allocation lots must be non-null and unique");
                quantity(allocation.quantity());
                LotView lot=repository.snapshot(farm,session,allocation.lotId()).orElseThrow(OperationsNotFoundException::new);
                valid(lot.productCode().equals(row.productCode()),"Allocation product must match session");
                valid(unit==null||unit==lot.unit(),"One record cannot mix ML and DOSE allocations");unit=lot.unit();
            }
            repository.allocations(farm,row,guard.authorize(farm,false),request.recordId(),request.allocations(),request.reason());
    }
    /** Internal part of the single owner amendment transaction, never a separate receipt or version advance. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void amendMaterials(UUID farm,SessionView row,Amendment request) {
        guard.authorize(farm,true);
        if(request.movementChanges()!=null)for(var move:request.movementChanges()){
            valid(move!=null&&move.expectedVersion()==row.version(),"Nested movement version must match amendment");
            declareMovement(farm,row,move);
        }
        var ids=new HashSet<UUID>();
        for(var allocation:request.allocationChanges()){
            if(allocation==null)throw new AppException(ErrorCode.INVALID_INPUT,"Allocation changes must have unique record IDs and the amendment version");
            valid(allocation.recordId()!=null&&ids.add(allocation.recordId())&&allocation.expectedVersion()==row.version(),"Allocation changes must have unique record IDs and the amendment version");
            valid(allocation.allocations()!=null&&!allocation.allocations().isEmpty()&&allocation.allocations().size()<=50,"Every amended record requires allocations");
            reason(allocation.reason(),true);declareAllocation(farm,row,allocation);
        }
        ensureNonNegative(farm,row.id());
    }
    @Transactional public SessionView confirm(UUID farm, UUID session, UUID movement, String key, ConfirmMovement request) {
        guard.lock(farm,false);var authorized=sessions.get(farm,session,true);UUID confirmer=guard.authorize(farm,false);
        if(!access.owner()&&!access.reviewer(farm,session,confirmer))throw new AppException(ErrorCode.FORBIDDEN);
        access.require(authorized);
        return guard.execute(farm,false,"POST",route(session,"movements/"+movement+"/confirm"),key,request,SessionView.class,()->{
            var row=sessions.get(farm,session,true);
            available(row.version()==request.expectedVersion(),"Session version changed");
            available(row.status()==SessionStatus.OPEN||row.status()==SessionStatus.SUBMITTED||row.status()==SessionStatus.UNDER_REVIEW||row.status()==SessionStatus.DISPUTED,"Session does not allow material confirmation");
            reason(request.reason(),true);var declaration=repository.movement(farm,session,movement);UUID actor=confirmer;
            if(declaration.actorId().equals(actor))throw new AppException(ErrorCode.FORBIDDEN,"Material declarations require an independent confirmer");
            available(!declaration.confirmed(),"Movement is already confirmed");
            repository.confirm(farm,row,movement,actor,request.reason());
            return repository.advance(farm,row,actor,"MATERIAL_CONFIRM",null,request.reason());
        });
    }
    @Transactional(readOnly=true) public List<ReconciliationLine> reconcile(UUID farm, UUID session) {
        execution.get(farm,session);return repository.reconcile(farm,session);
    }
    @Transactional(readOnly=true) public PageResponse<MovementView> movements(UUID farm, UUID session, int page, int size) {
        execution.get(farm,session);return repository.movements(farm,session,page,size);
    }
    private SessionView open(UUID farm, UUID session, long version) {
        var row=sessions.get(farm,session,true);
        available(row.version()==version,"Session version changed");
        available(row.status()==SessionStatus.OPEN,"Frozen material declarations require an owner amendment");return row;
    }
    private void ensureNonNegative(UUID farm, UUID session) {
        for(var row:repository.reconcile(farm,session))available(row.issued().signum()>=0&&row.used().signum()>=0&&row.returned().signum()>=0
                &&row.discarded().signum()>=0&&row.waste().signum()>=0&&row.difference().signum()>=0,"Declared use/return/loss exceeds issued quantity");
    }
    private static void quantity(BigDecimal value) {
        valid(value!=null&&value.signum()>0&&value.scale()<=6&&value.compareTo(MAX_QUANTITY)<=0,"Quantity must be positive, at most 999999999999.999999 and have at most six decimal places");
    }
    private static void reason(String value, boolean required) {
        valid(value==null||value.length()<=2000,"Reason is too long");
        valid(!required||value!=null&&!value.isBlank(),"An explanation is required");
    }
    private static String route(UUID session, String action) {return "/vaccination-execution-sessions/"+session+"/"+action;}
}
