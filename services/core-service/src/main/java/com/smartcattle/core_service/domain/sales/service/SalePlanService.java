package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.sales.policy.SaleWithdrawalPolicy;
import com.smartcattle.core_service.domain.sales.repository.SalePlanRepository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

@Service
@RequiredArgsConstructor
public class SalePlanService {
    private final FarmCommandGuard guard;
    private final SalePlanRepository repo;
    private final SaleWithdrawalPolicy withdrawal;
    private final Validator validator;

    @Transactional
    public Plan create(UUID farm,String key,CreateRequest request) {
        return guard.execute(farm,true,"POST","/sale-plans",key,request,Plan.class,()->{
            validate(request);validateItems(farm,request.items());
            withdrawal.requireReadyClearance(farm,readyCattle(request.items()),request.expectedSaleDate());
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            repo.create(farm,id,actor,request);repo.replaceItems(farm,id,request.items());
            repo.audit(farm,id,actor,"CREATE",null);
            return load(farm,id);
        });
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Plan get(UUID farm,UUID id) {guard.authorize(farm,true);return load(farm,id);}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Header> list(UUID farm,int page,int size) {guard.authorize(farm,true);return repo.list(farm,page,size);}

    @Transactional
    public Plan update(UUID farm,UUID id,String key,UpdateRequest request) {
        return guard.execute(farm,true,"PUT","/sale-plans/"+id,key,request,Plan.class,()->{
            validate(request);editable(farm,id,request.expectedVersion());
            List<UUID> readyIds=repo.items(farm,id).stream()
                    .filter(item->"READY".equals(item.preparationStatus()))
                    .map(Item::cattleId).toList();
            withdrawal.requireReadyClearance(farm,readyIds,request.expectedSaleDate());
            repo.update(farm,id,request);
            repo.audit(farm,id,guard.authorize(farm,true),"UPDATE","previousVersion="+request.expectedVersion());
            return load(farm,id);
        });
    }
    @Transactional
    public Plan replaceItems(UUID farm,UUID id,String key,ReplaceItemsRequest request) {
        return guard.execute(farm,true,"PUT","/sale-plans/"+id+"/items",key,request,Plan.class,()->{
            validate(request);editable(farm,id,request.expectedVersion());validateItems(farm,request.items());
            var header=repo.get(farm,id);
            withdrawal.requireReadyClearance(farm,readyCattle(request.items()),header.expectedSaleDate());
            repo.replaceItems(farm,id,request.items());repo.incrementVersion(farm,id);
            repo.audit(farm,id,guard.authorize(farm,true),"REPLACE_ITEMS","previousVersion="+request.expectedVersion());
            return load(farm,id);
        });
    }
    @Transactional
    public Plan cancel(UUID farm,UUID id,String key,CancelRequest request) {
        return guard.execute(farm,true,"POST","/sale-plans/"+id+"/cancel",key,request,Plan.class,()->{
            validate(request);editable(farm,id,request.expectedVersion());UUID actor=guard.authorize(farm,true);
            repo.cancel(farm,id,actor,request.reason());repo.audit(farm,id,actor,"CANCEL",request.reason().trim());
            return load(farm,id);
        });
    }
    private void validate(Object request) {
        valid(request!=null,"Request is required");
        valid(validator.validate(request).isEmpty(),"Invalid sale plan request");
    }
    private void validateItems(UUID farm,List<ItemRequest> items) {
        var seen=new HashSet<UUID>();
        for(var item:items)valid(seen.add(item.cattleId()),"Each cattle can appear only once in a plan");
        // Deterministic row-lock ordering, even though the shared farm lock already serializes commands.
        seen.stream().sorted().forEach(id->repo.requireEligible(farm,id));
    }
    private void editable(UUID farm,UUID id,long version) {
        var old=repo.get(farm,id);
        available(List.of("PLANNED","PARTIALLY_SOLD").contains(old.status()),"Cancelled or completed sale plan cannot be edited");
        available(old.version()==version,"Sale plan changed; reload before editing");
    }
    private Plan load(UUID farm,UUID id) {
        var h=repo.get(farm,id);var items=repo.items(farm,id);
        var reasons=new ArrayList<Reason>();
        if(h.status().equals("CANCELLED"))reasons.add(new Reason("PLAN_CANCELLED",null));
        if(h.status().equals("COMPLETED"))reasons.add(new Reason("PLAN_COMPLETED",null));
        if(items.isEmpty())reasons.add(new Reason("NO_ITEMS",null));
        BigDecimal weight=BigDecimal.ZERO,revenue=new BigDecimal("0.00");
        boolean missingWeight=false;
        for(var item:items) {
            if(!item.eligible())reasons.add(new Reason("CATTLE_INELIGIBLE",item.cattleId()));
            if(item.expectedWeightKg()==null) {missingWeight=true;reasons.add(new Reason("MISSING_WEIGHT",item.cattleId()));}
            else weight=weight.add(item.expectedWeightKg());
            if(item.expectedPricePerKg()==null)reasons.add(new Reason("MISSING_PRICE",item.cattleId()));
            if(item.expectedAmount()!=null)revenue=revenue.add(item.expectedAmount());
        }
        List<UUID> pendingIds=items.stream()
                .filter(item->!"SOLD".equals(item.preparationStatus()))
                .map(Item::cattleId).toList();
        reasons.addAll(withdrawal.planReasons(farm,pendingIds,h.expectedSaleDate()));
        var estimate=new Estimate("VND",items.size(),missingWeight||items.isEmpty()?null:weight,
                reasons.isEmpty()?revenue:null,List.copyOf(reasons));
        return new Plan(h.id(),h.farmId(),h.name(),h.expectedSaleDate(),h.selectionCriteria(),h.note(),h.status(),h.version(),
                h.createdBy(),h.createdAt(),h.updatedAt(),h.cancelReason(),h.cancelledBy(),h.cancelledAt(),List.copyOf(items),estimate);
    }

    private static List<UUID> readyCattle(List<ItemRequest> items) {
        return items.stream().filter(i->i.preparationStatus()==PreparationStatus.READY).map(ItemRequest::cattleId).toList();
    }
}
