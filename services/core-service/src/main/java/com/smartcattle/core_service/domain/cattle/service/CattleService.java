package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;

import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.*;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.api.BarnSlotAllocation;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.spi.CattleIntakeEffects;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class CattleService {
    private final CattleChangePublisher changes;
    private final FarmCommandGuard guard;
    private final CattleRepository repo;
    private final CatalogLookup catalogs;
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
        return guard.execute(farm,true,"POST","/cattle",key,r,CattleResponse.class,()->{
            features.requireIncrease(farm,Capacity.ACTIVE_CATTLE,1);
            validateAge(r.birthDate(),r.estimatedAgeMonths(),r.entryDate());
            Integer slot=r.barnId()==null?null:slots.entering(farm,allocate(farm,r.barnId()),null);
            if(r.productionBatchId()!=null) activeBatch(farm,r.productionBatchId(),r.entryDate());
            UUID id=UUID.randomUUID(),user=guard.authorize(farm,true);
            repo.insert(farm,id,user,r,slot); repo.audit(farm,id,user,"CREATE");
            effects.intake(farm,id,user,r.productionBatchId(),r.entryDate());
            var result=repo.get(farm,id);
            changes.cattle(user,result);
            return result;
        });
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
            if(Objects.equals(old.barnId(),r.toBarnId())) throw new AppException(ErrorCode.CONFLICT,"Cattle is already in this barn");
            LocalDateTime previous=repo.lastMovement(farm,id);
            if(r.movedAt().toLocalDate().isBefore(old.entryDate()) || (previous!=null && r.movedAt().isBefore(previous)))
                throw new AppException(ErrorCode.INVALID_INPUT,"Movement cannot precede intake or last movement");
            Integer slot=slots.entering(farm,allocate(farm,r.toBarnId()),r.slotNo());
            UUID user=guard.authorize(farm,true);
            var moved=repo.move(farm,id,user,old.barnId(),r,slot); repo.audit(farm,id,user,"MOVEMENT");
            changes.cattle(user,repo.get(farm,id)); return moved;
        });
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
