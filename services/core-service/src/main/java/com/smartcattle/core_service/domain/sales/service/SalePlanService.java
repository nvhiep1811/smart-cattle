package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.sales.policy.SaleWithdrawalPolicy;
import com.smartcattle.core_service.domain.sales.repository.SalePlanRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleWeighRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;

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
    private final SaleWeighRepository weighs;
    private final WorkTaskLifecycleService work;
    private final com.smartcattle.core_service.domain.operations.acceptance.SaleRun run;
    private final com.smartcattle.core_service.domain.operations.shared.OperationsClock clock;
    /** A buyer's time a little in the past still counts (the deal made as the truck turns up). */
    private static final long PICKUP_GRACE_MINUTES = 15;

    @Transactional
    public Plan create(UUID farm,String key,CreateRequest request) {
        return guard.execute(farm,true,"POST","/sale-plans",key,request,Plan.class,()->{
            validate(request);validateItems(farm,request.items());notPast(request.pickupAt());
            withdrawal.requireReadyClearance(farm,readyCattle(request.items()),request.expectedSaleDate());
            clearAtPickup(farm,request.items().stream().map(ItemRequest::cattleId).toList(),request.pickupAt());
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            UUID lot=oneLot(farm,id,request.items());
            repo.create(farm,id,actor,request,lot);repo.replaceItems(farm,id,priced(request.items(),request.pricePerKg()));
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
            if(request.pickupAt()!=null&&!request.pickupAt().equals(repo.get(farm,id).pickupAt())) {
                notPast(request.pickupAt());
                // A new buyer's time: every cow still to deliver must be clear of withdrawal by then.
                clearAtPickup(farm,repo.items(farm,id).stream().filter(i->!"SOLD".equals(i.preparationStatus()))
                        .map(Item::cattleId).toList(),request.pickupAt());
            }
            followPickup(farm,id,key,request.pickupAt());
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
            // The run names its cows when handed out: they change before it, or after it is called off or done.
            available(weighs.of(farm,id).filter(w->List.of("PLANNED","IN_PROGRESS").contains(w.status())).isEmpty(),
                    "The weighing is handed out: call it off before changing the cows");
            var header=repo.get(farm,id);
            withdrawal.requireReadyClearance(farm,readyCattle(request.items()),header.expectedSaleDate());
            clearAtPickup(farm,request.items().stream().map(ItemRequest::cattleId).toList(),header.pickupAt());
            repo.setLot(farm,id,oneLot(farm,id,request.items()));
            repo.replaceItems(farm,id,priced(request.items(),header.pricePerKg()));repo.incrementVersion(farm,id);
            repo.audit(farm,id,guard.authorize(farm,true),"REPLACE_ITEMS","previousVersion="+request.expectedVersion());
            return load(farm,id);
        });
    }
    @Transactional
    public Plan cancel(UUID farm,UUID id,String key,CancelRequest request) {
        return guard.execute(farm,true,"POST","/sale-plans/"+id+"/cancel",key,request,Plan.class,()->{
            validate(request);editable(farm,id,request.expectedVersion());UUID actor=guard.authorize(farm,true);
            // Cows already delivered stay sold: such a ticket is closed (đóng phiếu), never cancelled.
            available(!"PARTIALLY_SOLD".equals(repo.get(farm,id).status()),"Some cows are delivered already: close the ticket instead");
            callOffWeighing(farm,id,key,"Phiếu xuất bán đã huỷ: "+request.reason().trim());
            repo.cancel(farm,id,actor,request.reason());repo.audit(farm,id,actor,"CANCEL",request.reason().trim());
            return load(farm,id);
        });
    }
    /** Đóng phiếu: a ticket partly delivered ends; the cows not delivered leave it and its weighing is called off. */
    @Transactional
    public Plan close(UUID farm,UUID id,String key,CloseRequest request) {
        return guard.execute(farm,true,"POST","/sale-plans/"+id+"/close",key,request,Plan.class,()->{
            validate(request);editable(farm,id,request.expectedVersion());UUID actor=guard.authorize(farm,true);
            available("PARTIALLY_SOLD".equals(repo.get(farm,id).status()),"Only a partly delivered ticket is closed; cancel one with nothing delivered");
            callOffWeighing(farm,id,key,"Phiếu xuất bán đã đóng: "+request.reason().trim());
            repo.close(farm,id);repo.audit(farm,id,actor,"CLOSE",request.reason().trim());
            return load(farm,id);
        });
    }
    /**
     * No cow still in withdrawal at the buyer's time goes on a ticket (no override, no margin): refused with the cows'
     * tags. A ticket without a buyer's time keeps the older rule (cows marked READY by the expected day).
     */
    private void clearAtPickup(UUID farm,List<UUID> cattle,java.time.LocalDateTime at) {
        if(at==null||cattle.isEmpty())return;
        var times=new LinkedHashMap<UUID,java.time.LocalDateTime>();cattle.forEach(c->times.put(c,at));
        var blocked=withdrawal.clearances(farm,times).entrySet().stream().filter(e->!e.getValue().safe()).map(Map.Entry::getKey).toList();
        available(blocked.isEmpty(),"Cattle still in withdrawal at the pickup time: "+String.join(", ",repo.codesOf(farm,blocked)));
    }
    /** The buyer comes at a time still ahead (a few minutes back at most). */
    private void notPast(java.time.LocalDateTime pickupAt) {
        valid(pickupAt==null||!pickupAt.isBefore(clock.now().minusMinutes(PICKUP_GRACE_MINUTES)),"The pickup time is already past");
    }
    /** The cows' one lot (null when none of them is in a lot); a second open ticket for that lot is refused. */
    private UUID oneLot(UUID farm,UUID id,List<ItemRequest> items) {
        var lots=repo.lotsOf(farm,items.stream().map(ItemRequest::cattleId).toList());
        valid(lots.size()<=1,"A sale ticket takes the cows of one lot");
        UUID lot=lots.isEmpty()?null:lots.getFirst();
        if(lot!=null)available(!repo.openTicketOf(farm,lot,id),"This lot has an open sale ticket already");
        return lot;
    }
    /** A cow without its own price takes the price agreed for the ticket. */
    private static List<ItemRequest> priced(List<ItemRequest> items,BigDecimal pricePerKg) {
        if(pricePerKg==null)return items;
        return items.stream().map(i->i.expectedPricePerKg()!=null?i
                :new ItemRequest(i.cattleId(),i.expectedWeightKg(),pricePerKg,i.preparationStatus(),i.note())).toList();
    }
    /** The weighing not started moves with the buyer's new time (keeping its length); one under way keeps its time. */
    private void followPickup(UUID farm,UUID id,String key,java.time.LocalDateTime pickupAt) {
        if(pickupAt==null)return;
        var task=weighs.open(farm,id);
        if(task.isEmpty()||pickupAt.equals(task.get().scheduledAt()))return;
        available("PLANNED".equals(task.get().status()),"The weighing is under way: its time cannot move");
        var length=java.time.Duration.between(task.get().scheduledAt(),task.get().dueAt());
        var due=pickupAt.plus(length);
        work.patch(farm,task.get().id(),"sale-plan-move:"+keyOf(key),
                new WorkTaskDtos.PatchRequest(task.get().version(),null,null,false,pickupAt,due,null,null,due));
    }
    /** The command's own key for the work it changes; a fresh one when the caller sent none. */
    private static String keyOf(String key) {return key==null||key.isBlank()?UUID.randomUUID().toString():key;}
    /**
     * The ticket's run not decided yet goes with it, saying why, even when handed in (called off work is never charged
     * late); cows already on the truck keep their readings for the owner's usual review.
     */
    private void callOffWeighing(UUID farm,UUID id,String key,String why) {
        weighs.of(farm,id).ifPresent(task->run.callOff(farm,task.workTaskId(),guard.authorize(farm,true),why));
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
                h.createdBy(),h.createdAt(),h.updatedAt(),h.cancelReason(),h.cancelledBy(),h.cancelledAt(),List.copyOf(items),estimate,
                h.productionBatchId(),h.buyer(),h.pricePerKg(),h.pickupAt());
    }

    private static List<UUID> readyCattle(List<ItemRequest> items) {
        return items.stream().filter(i->i.preparationStatus()==PreparationStatus.READY).map(ItemRequest::cattleId).toList();
    }
}
