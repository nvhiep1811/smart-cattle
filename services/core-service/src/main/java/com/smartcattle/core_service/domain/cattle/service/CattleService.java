package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;

import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;
import com.smartcattle.core_service.domain.cattle.api.CattleIsolation;
import com.smartcattle.core_service.domain.cattle.api.CattleWeighIns;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.*;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.api.LotBarnMovements;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.api.BarnSlotAllocation;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.spi.CattleIntakeEffects;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class CattleService implements CattleIsolation, CattleWeighIns, com.smartcattle.core_service.domain.cattle.api.CattleRelocation,
        com.smartcattle.core_service.domain.cattle.api.CattleAdmissions {
    private final CattleChangePublisher changes;
    private final FarmCommandGuard guard;
    private final CattleRepository repo;
    private final CatalogLookup catalogs;
    private final LotBarnMovements lotBarns;
    private final CattleMovementValidation movementValidation;
    private final CattleIntakeEffects effects;
    private final BarnSlotAllocation slots;
    private final SubscriptionFeatureGuard features;
    public CattleResponse get(UUID farm,UUID id) { guard.authorize(farm,false); return repo.get(farm,id); }
    public PageResponse<CattleResponse> list(UUID farm,CattleFilter filter,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size);
        if((filter.minAgeMonths()!=null && filter.minAgeMonths()<0) || (filter.maxAgeMonths()!=null && filter.maxAgeMonths()<0)
                || (filter.minAgeMonths()!=null && filter.maxAgeMonths()!=null && filter.minAgeMonths()>filter.maxAgeMonths())
                || (filter.search()!=null && filter.search().length()>200))
            throw new AppException(ErrorCode.INVALID_INPUT);
        return repo.list(farm,filter,page,size);
    }
    @Transactional
    public CattleResponse create(UUID farm,String key,CreateCattleRequest r) {
        return guard.execute(farm,true,"POST","/cattle",key,r,CattleResponse.class,()->repo.get(farm,admitted(farm,guard.authorize(farm,true),r)));
    }
    /** A cow of an accepted intake joins the herd as one typed in would; the owner accepting holds the farm lock. */
    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public UUID admit(UUID farm,UUID actor,CreateCattleRequest r) { return admitted(farm,actor,r); }
    private UUID admitted(UUID farm,UUID user,CreateCattleRequest r) {
        var req=placed(farm,r);
        features.requireIncrease(farm,Capacity.ACTIVE_CATTLE,1);
        validateAge(req.birthDate(),req.estimatedAgeMonths(),req.entryDate());
        Integer slot=req.barnId()==null?null:slots.entering(farm,allocate(farm,req.barnId()),null);
        if(req.productionBatchId()!=null) activeBatch(farm,req.productionBatchId(),req.entryDate());
        UUID id=UUID.randomUUID();
        repo.insert(farm,id,user,req,slot); repo.audit(farm,id,user,"CREATE");
        effects.intake(farm,id,user,req.productionBatchId(),req.entryDate());
        changes.cattle(user,repo.get(farm,id));
        return id;
    }
    @Transactional
    public CattleResponse update(UUID farm,UUID id,String key,UpdateCattleRequest r) {
        return guard.execute(farm,true,"PATCH","/cattle/"+id,key,r,CattleResponse.class,()->{
            var old=active(farm,id);
            LocalDate birth=r.birthDate()!=null?r.birthDate():r.estimatedAgeMonths()!=null?null:old.birthDate();
            Integer age=r.estimatedAgeMonths()!=null?r.estimatedAgeMonths():r.birthDate()!=null?null:old.estimatedAgeMonths();
            if(r.birthDate()!=null && r.estimatedAgeMonths()!=null) throw new AppException(ErrorCode.INVALID_INPUT);
            validateAge(birth,age,old.entryDate());
            UUID batch=r.productionBatchId()==null?old.productionBatchId():r.productionBatchId();
            if(!Objects.equals(batch,old.productionBatchId())) {
                if(repo.hasOperations(farm,id)) throw new AppException(ErrorCode.CONFLICT,"Batch cannot change after operations");
                fits(farm,old.barnId(),batch);
                activeBatch(farm,batch,old.entryDate());
                effects.reassign(farm,id,batch);
            }
            repo.update(farm,id,name(r.code(),old.code()),name(r.breed(),old.breed()),r.sex()==null?old.sex():r.sex(),birth,age,batch,r.note()==null?old.note():r.note());
            repo.audit(farm,id,guard.authorize(farm,true),"UPDATE");
            var result=repo.get(farm,id);
            changes.cattle(guard.authorize(farm,true),result);
            return result;
        });
    }
    @Transactional
    public CattleResponse delete(UUID farm,UUID id,String key) {
        return guard.execute(farm,true,"DELETE","/cattle/"+id,key,Map.of(),CattleResponse.class,()->{
            var old=active(farm,id);
            if(repo.hasOperations(farm,id)) throw new AppException(ErrorCode.CONFLICT,"Only unused mistaken profiles can be deleted");
            effects.voidMistakenIntake(farm,id,guard.authorize(farm,true));
            repo.delete(farm,id); repo.audit(farm,id,guard.authorize(farm,true),"DELETE");
            changes.deletedCattle(farm,guard.authorize(farm,true),id);
            return new CattleResponse(old.id(),old.farmId(),old.code(),old.breed(),old.sex(),old.birthDate(),old.estimatedAgeMonths(),
                    old.status(),old.barnId(),old.productionBatchId(),old.note(),old.source(),old.entryDate(),old.purchasePrice(),
                    old.initialWeightKg(),old.initialHealthStatus(),old.createdAt(),Instant.now(),Instant.now());
        });
    }
    @Transactional
    public MovementResponse move(UUID farm,UUID id,String key,MovementRequest r) {
        return guard.execute(farm,true,"POST","/cattle/"+id+"/movements",key,r,MovementResponse.class,()->{
            var old=active(farm,id);
            requireMovableAt(farm, old, r.toBarnId(), r.movedAt());
            var target = catalogs.requireBarn(farm, r.toBarnId());
            return moveToBarn(farm, old, target, guard.authorize(farm, true), r);
        });
    }
    private record GroupMovementReceipt(List<MovementResponse> movements) { }

    @Transactional
    public List<MovementResponse> moveGroup(UUID farm, String key, GroupMovementRequest r) {
        return guard.execute(farm, true, "POST", "/cattle/movements", key, r, GroupMovementReceipt.class, () -> {
            if (new HashSet<>(r.cattleIds()).size() != r.cattleIds().size())
                throw new AppException(ErrorCode.INVALID_INPUT, "A cow is listed twice");
            var cows = r.cattleIds().stream().map(id -> active(farm, id)).toList();
            UUID lot = movementValidation.commonLot(cows);
            if (lot == null) throw new AppException(ErrorCode.INVALID_INPUT, "The cattle must belong to a lot");

            for (var cow : cows) requireMovableAt(farm, cow, r.toBarnId(), r.movedAt());
            var target = catalogs.requireBarn(farm, r.toBarnId());
            boolean vacant = movementValidation.validateDestination(farm, target.id(), lot, cows.size());
            UUID actor = guard.authorize(farm, true);
            if (vacant) lotBarns.claimVacantBarn(farm, lot, target.id(), actor);

            String reason = r.reason() == null || r.reason().isBlank() ? "Chuyển chuồng" : r.reason().strip();
            var request = new MovementRequest(target.id(), r.movedAt(), reason);
            var movements = new ArrayList<MovementResponse>(cows.size());
            for (var cow : cows) {
                Integer slot = slots.entering(farm, target, null);
                movements.add(recordMovement(farm, cow, actor, request, slot));
            }
            return new GroupMovementReceipt(movements);
        }).movements();
    }

    private void requireMovableAt(UUID farm, CattleResponse cow, UUID barn, LocalDateTime movedAt) {
        if (Objects.equals(cow.barnId(), barn))
            throw new AppException(ErrorCode.CONFLICT, "Cattle is already in this barn");
        LocalDateTime previous = repo.lastMovement(farm, cow.id());
        if (movedAt.toLocalDate().isBefore(cow.entryDate()) || (previous != null && movedAt.isBefore(previous)))
            throw new AppException(ErrorCode.INVALID_INPUT, "Movement cannot precede intake or last movement");
    }

    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void isolate(UUID farm,UUID id,UUID isolationBarn,UUID actor,LocalDateTime at,String reason) {
        var target=catalogs.requireBarn(farm,isolationBarn);
        // A farm without an isolation barn uses an empty one: no animal and no lot in it.
        boolean empty=target.occupancy()==0 && catalogs.runningLot(farm,target.id()).isEmpty();
        if(!isolation(target) && !empty) throw new AppException(ErrorCode.INVALID_INPUT,"Separate into an isolation barn or an empty one");
        var old=active(farm,id);
        if(Objects.equals(old.barnId(),isolationBarn)) return;
        allocate(farm,isolationBarn);
        Integer slot=slots.entering(farm,target,null);
        repo.move(farm,id,actor,old.barnId(),new MovementRequest(isolationBarn,at,reason),slot); repo.audit(farm,id,actor,"MOVEMENT");
        lotBarns.releaseAfterDeparture(farm, old.productionBatchId(), old.barnId(), actor);
        changes.cattle(actor,repo.get(farm,id));
    }
    @Transactional
    public GrowthResponse addGrowth(UUID farm,UUID id,String key,GrowthRequest r) {
        return guard.execute(farm,false,"POST","/cattle/"+id+"/growth-records",key,r,GrowthResponse.class,()->{
            var old=active(farm,id);
            if(r.measuredAt().toLocalDate().isBefore(old.entryDate())) throw new AppException(ErrorCode.INVALID_INPUT,"Measurement precedes intake");
            UUID user=guard.authorize(farm,false);
            var weight=repo.addGrowth(farm,id,user,r); repo.audit(farm,id,user,"GROWTH");
            changes.growth(farm,user,weight); return weight;
        });
    }
    @Override @Transactional(propagation=Propagation.MANDATORY)
    public void weighIn(UUID farm,UUID id,UUID actor,LocalDateTime at,java.math.BigDecimal kg,String note) {
        var old=active(farm,id);
        if(at.toLocalDate().isBefore(old.entryDate())) throw new AppException(ErrorCode.INVALID_INPUT,"Measurement precedes intake");
        var weight=repo.addGrowth(farm,id,actor,new GrowthRequest(at,kg,note)); repo.audit(farm,id,actor,"GROWTH");
        changes.growth(farm,actor,weight);
    }
    public PageResponse<GrowthResponse> growth(UUID farm,UUID id,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); repo.get(farm,id); return repo.growth(farm,id,page,size);
    }
    public PageResponse<GrowthResponse> latestGrowth(UUID farm, UUID id, int page, int size) {
        guard.authorize(farm, false); PageResponse.validate(page, size); repo.get(farm, id); return repo.latestGrowth(farm, id, page, size);
    }
    public PageResponse<HistoryResponse> history(UUID farm,UUID id,HistoryType type,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); repo.get(farm,id); return repo.history(farm,id,type,page,size);
    }
    public void legacyIntake(UUID farm,UUID id) {
        guard.authorize(farm,true); repo.get(farm,id);
        throw new AppException(ErrorCode.CONFLICT,"Intake is created atomically with cattle and cannot be repeated");
    }
    private CattleResponse active(UUID farm,UUID id) {
        var cow=repo.get(farm,id);
        if(cow.status()!=Status.ACTIVE) throw new AppException(ErrorCode.CONFLICT,"Cattle is no longer active");
        return cow;
    }
    private BarnResponse allocate(UUID farm,UUID barn) {
        var target=catalogs.requireBarn(farm,barn);
        if(target.status()!=BarnStatus.ACTIVE || target.occupancy()>=target.capacity()) throw new AppException(ErrorCode.CONFLICT,"Barn is inactive or full");
        return target;
    }
    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void relocate(UUID farm,UUID id,UUID barn,UUID actor,LocalDateTime at,String reason) {
        var cow=repo.get(farm,id);
        if(cow.status()!=Status.ACTIVE || Objects.equals(cow.barnId(),barn)) return;
        moveToBarn(farm, cow, catalogs.requireBarn(farm, barn), actor, new MovementRequest(barn, at, reason));
    }
    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void release(UUID farm,UUID id,UUID barn,UUID actor,LocalDateTime at,String reason) {
        var target=catalogs.requireBarn(farm,barn);
        if(isolation(target)) throw new AppException(ErrorCode.INVALID_INPUT,"Return to a barn that is not for isolation");
        var old=active(farm,id);
        if (Objects.equals(old.barnId(), barn)) {
            if (old.productionBatchId() != null) movementValidation.validateMoveGroup(farm, List.of(id), barn);
            return;
        }
        moveToBarn(farm, old, target, actor, new MovementRequest(barn, at, reason));
    }

    private MovementResponse moveToBarn(UUID farm, CattleResponse cow, BarnResponse target, UUID actor, MovementRequest request) {
        boolean vacant = movementValidation.validateDestination(farm, target.id(), cow.productionBatchId());
        Integer slot = slots.entering(farm, target, request.slotNo());
        if (vacant && cow.productionBatchId() != null)
            lotBarns.claimVacantBarn(farm, cow.productionBatchId(), target.id(), actor);
        return recordMovement(farm, cow, actor, request, slot);
    }

    private MovementResponse recordMovement(UUID farm, CattleResponse cow, UUID actor, MovementRequest request, Integer slot) {
        var moved = repo.move(farm, cow.id(), actor, cow.barnId(), request, slot);
        repo.audit(farm, cow.id(), actor, "MOVEMENT");
        lotBarns.releaseAfterDeparture(farm, cow.productionBatchId(), cow.barnId(), actor);
        changes.cattle(actor, repo.get(farm, cow.id()));
        return moved;
    }

    private static boolean isolation(BarnResponse barn) {
        return barn.layout()!=null && barn.layout().purpose()==BarnPurpose.ISOLATION;
    }
    /** A barn holds one lot: an animal named for a lot stands in one of its barns, and one put in a barn joins the barn's lot. */
    private CreateCattleRequest placed(UUID farm,CreateCattleRequest r) {
        UUID barn=r.barnId(),lot=r.productionBatchId();
        if(barn==null && lot!=null) barn=catalogs.requireBatch(farm,lot).barnId();
        if(barn!=null && lot==null && !isolation(catalogs.requireBarn(farm,barn)))
            lot=catalogs.runningLot(farm,barn).map(BatchResponse::id).orElse(null);
        fits(farm,barn,lot);
        if(Objects.equals(barn,r.barnId()) && Objects.equals(lot,r.productionBatchId())) return r;
        return new CreateCattleRequest(r.code(),r.breed(),r.sex(),r.birthDate(),r.estimatedAgeMonths(),r.source(),r.entryDate(),
                r.purchasePrice(),r.initialWeightKg(),r.initialHealthStatus(),barn,lot,r.note());
    }
    private void fits(UUID farm,UUID barnId,UUID lotId) {
        BarnResponse barn=barnId==null?null:catalogs.requireBarn(farm,barnId);
        if(barn!=null && isolation(barn)) return;
        var running=barnId==null?Optional.<BatchResponse>empty():catalogs.runningLot(farm,barnId);
        if(running.isPresent() && !running.get().id().equals(lotId))
            throw new AppException(ErrorCode.INVALID_INPUT,"Animals in this barn belong to its lot");
        if(lotId!=null) {
            var homes=catalogs.requireBatch(farm,lotId).barnIds();
            if(!homes.isEmpty() && !homes.contains(barnId)) throw new AppException(ErrorCode.INVALID_INPUT,"A lot stays in its barns");
        }
    }
    private void activeBatch(UUID farm,UUID batch,LocalDate entry) {
        var target=catalogs.requireBatch(farm,batch);
        if(target.status()!=BatchStatus.ACTIVE) throw new AppException(ErrorCode.CONFLICT,"Batch is completed");
        if(entry.isBefore(target.startDate())) throw new AppException(ErrorCode.INVALID_INPUT,"Entry precedes batch start");
    }
    private static String name(String incoming,String fallback) {
        if(incoming==null)return fallback;
        if(incoming.isBlank())throw new AppException(ErrorCode.INVALID_INPUT);
        return incoming.trim();
    }
    private void validateAge(LocalDate birth,Integer age,LocalDate entry) {
        if((birth==null)==(age==null) || (birth!=null && birth.isAfter(entry)))
            throw new AppException(ErrorCode.INVALID_INPUT,"Provide birthDate OR estimatedAgeMonths; birth must not follow entry");
    }
}
