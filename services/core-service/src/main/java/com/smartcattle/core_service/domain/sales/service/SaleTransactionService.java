package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.catalog.api.LotCompletion;
import com.smartcattle.core_service.domain.catalog.api.LotBarnMovements;
import com.smartcattle.core_service.domain.sales.policy.SaleChronologyPolicy;
import com.smartcattle.core_service.domain.sales.policy.SaleWithdrawalPolicy;
import com.smartcattle.core_service.domain.sales.repository.SalePlanRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleTransactionRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleTransactionRepository.LinkedPlanItem;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;

import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.command.CommandReplayPolicy;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

@Service @RequiredArgsConstructor
public class SaleTransactionService {
    private final CattleRepository cattleRepository;
    private final CattleChangePublisher changes;
    private final FarmCommandGuard guard;
    private final SaleTransactionRepository repo;
    private final SaleChronologyPolicy chronology;
    private final SaleWithdrawalPolicy withdrawal;
    private final SalePlanRepository plans;
    private final Validator validator;
    private final LotCompletion lots;
    private final LotBarnMovements lotBarns;
    private final com.smartcattle.core_service.domain.operations.careplan.LotWorkAfterExit lotWork;
    private final com.smartcattle.core_service.domain.sales.repository.SaleWeighRepository weighs;
    private final com.smartcattle.core_service.domain.operations.acceptance.SaleRun run;
    @Transactional
    public Preview preview(UUID farm,String key,PreviewRequest request) {
        // A legacy scrubbed preview must never be regenerated with a new validity window.
        return guard.execute(farm,true,"POST","/sale-transactions/preview",key,request,Preview.class,
                CommandReplayPolicy.REQUIRE_STORED_RESPONSE,()->{
            validate(request);var seen=new HashSet<UUID>();
            for(var row:request.items())valid(seen.add(row.cattleId()),"Each cattle can appear only once in a sale");
            var codes=new HashMap<UUID,String>();
            var checks=chronology.prepareChecks(farm,seen,request.soldAt());
            seen.stream().sorted().forEach(c->codes.put(c,checks.check(c)));
            withdrawal.requireClearForSale(farm,seen,request.soldAt());
            withdrawal.requireUrgentReviewsResolved(farm, seen);
            var linked=repo.linkedPlanItems(farm,request.items().stream().map(LineRequest::salePlanItemId).toList());
            var lines=new ArrayList<Line>();BigDecimal weight=BigDecimal.ZERO,total=new BigDecimal("0.00");
            for(var row:request.items()) {
                var amount=row.actualWeightKg().multiply(row.pricePerKg()).setScale(2,RoundingMode.HALF_UP);
                lines.add(new Line(row.cattleId(),codes.get(row.cattleId()),row.actualWeightKg(),row.pricePerKg(),amount,row.salePlanItemId(),
                        planVersion(linked,row.cattleId(),row.salePlanItemId()),trim(row.note())));
                weight=weight.add(row.actualWeightKg());total=total.add(amount);
            }
            var p=new Preview(UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(900),request.soldAt(),trim(request.buyerInfo()),
                    trim(request.documentCode()),trim(request.note()),lines.size(),weight,total,List.copyOf(lines));
            repo.storePreview(farm,guard.authorize(farm,true),p);return p;
        });
    }
    @Transactional
    public Sale confirm(UUID farm,String key,ConfirmRequest request) {
        Sale confirmedSale=guard.execute(farm,true,"POST","/sale-transactions/confirm",key,request,Sale.class,()->{
            validate(request);UUID actor=guard.authorize(farm,true);var stored=repo.preview(farm,actor,request.previewId());
            if(stored.saleId()!=null)return repo.get(farm,stored.saleId());
            available(!stored.expired(),"Sale preview expired; create a new preview");
            var p=stored.preview();
            var cattleIds=p.items().stream().map(Line::cattleId).toList();
            var checks=chronology.prepareChecks(farm,cattleIds,p.soldAt());
            var linked=repo.linkedPlanItems(farm,p.items().stream().map(Line::salePlanItemId).toList());
            for(var row:p.items().stream().sorted(Comparator.comparing(line->line.cattleId())).toList()) {
                checks.check(row.cattleId());
                available(Objects.equals(planVersion(linked,row.cattleId(),row.salePlanItemId()),row.planVersion()),"Linked plan changed; preview again");
            }
            withdrawal.requireClearForSale(farm,cattleIds,p.soldAt());
            withdrawal.requireUrgentReviewsResolved(farm, cattleIds);
            UUID sale=UUID.randomUUID();repo.insert(farm,actor,sale,p);
            var affected=new TreeSet<UUID>();var left=new TreeSet<UUID>();
            for(var row:p.items()) {
                UUID lot=chronology.closeAt(farm,row.cattleId(),p.soldAt());repo.markSold(farm,row.cattleId(),actor);
                if(lot!=null)left.add(lot);
                var sold = cattleRepository.get(farm, row.cattleId());
                lotBarns.releaseAfterDeparture(farm, sold.productionBatchId(), sold.barnId(), actor);
                changes.cattle(actor, sold);
                affected.addAll(plans.markCattleSold(farm,row.cattleId()));
            }
            // A lot whose last cow this sale took ends with it.
            // …and the lot's handed-out work follows its cows (called off, or given again for those left).
            for(UUID lot:left)lotWork.cowsLeft(farm,lot,lots.completeIfEmpty(farm,lot,actor));
            for(UUID plan:affected) {
                plans.reconcileStatus(farm,plan);plans.incrementVersion(farm,plan);
                plans.audit(farm,plan,actor,"SALE_CONFIRMED","saleTransactionId="+sale);
                followRun(farm,plan,actor,cattleIds);
            }
            repo.finish(farm,actor,p.id(),sale);return repo.get(farm,sale);
        });
        repo.suppressConfirmationResponse(farm,guard.authorize(farm,true),key);
        return confirmedSale;
    }
    /** One cow of a delivery: its accepted weight, its price, its ticket line and the time it went on the truck. */
    public record DeliveryLine(UUID cattleId,BigDecimal weightKg,BigDecimal pricePerKg,UUID salePlanItemId,java.time.LocalDateTime soldAt) {}
    /**
     * A delivery confirmed on its ticket (Xác nhận đã giao): one sale whose cows are each sold at the time they boarded
     * (the sale's own time is the last of them), checked and recorded as a confirmed sale is. The caller holds the farm
     * lock as owner and has accepted the cows' readings first.
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID deliver(UUID farm,UUID actor,String buyer,String note,List<DeliveryLine> rows) {
        valid(!rows.isEmpty()&&rows.size()<=200,"A delivery sells 1 to 200 cattle");
        var linked=repo.linkedPlanItems(farm,rows.stream().map(DeliveryLine::salePlanItemId).toList());
        var lines=new ArrayList<Line>();BigDecimal weight=BigDecimal.ZERO,total=new BigDecimal("0.00");
        java.time.LocalDateTime last=null;
        for(var row:rows.stream().sorted(Comparator.comparing(DeliveryLine::cattleId)).toList()) {
            String code=chronology.check(farm,row.cattleId(),row.soldAt());
            withdrawal.requireClearForSale(farm,List.of(row.cattleId()),row.soldAt());
            var amount=row.weightKg().multiply(row.pricePerKg()).setScale(2,RoundingMode.HALF_UP);
            lines.add(new Line(row.cattleId(),code,row.weightKg(),row.pricePerKg(),amount,row.salePlanItemId(),
                    planVersion(linked,row.cattleId(),row.salePlanItemId()),null));
            weight=weight.add(row.weightKg());total=total.add(amount);
            if(last==null||row.soldAt().isAfter(last))last=row.soldAt();
        }
        var p=new Preview(UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),last,trim(buyer),null,trim(note),
                lines.size(),weight,total,List.copyOf(lines));
        var times=new HashMap<UUID,java.time.LocalDateTime>();rows.forEach(row->times.put(row.cattleId(),row.soldAt()));
        UUID sale=UUID.randomUUID();repo.insert(farm,actor,sale,p,times);
        var affected=new TreeSet<UUID>();var left=new TreeSet<UUID>();
        for(var row:rows) {
            UUID lot=chronology.closeAt(farm,row.cattleId(),row.soldAt());repo.markSold(farm,row.cattleId(),actor);
            if(lot!=null)left.add(lot);
            var sold = cattleRepository.get(farm, row.cattleId());
            lotBarns.releaseAfterDeparture(farm, sold.productionBatchId(), sold.barnId(), actor);
            changes.cattle(actor, sold);
            affected.addAll(plans.markCattleSold(farm,row.cattleId()));
        }
        for(UUID lot:left)lotWork.cowsLeft(farm,lot,lots.completeIfEmpty(farm,lot,actor));
        for(UUID plan:affected) {
            plans.reconcileStatus(farm,plan);plans.incrementVersion(farm,plan);
            plans.audit(farm,plan,actor,"SALE_CONFIRMED","saleTransactionId="+sale);
        }
        repo.finish(farm,actor,p.id(),sale);
        return sale;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Sale get(UUID farm,UUID id) {guard.authorize(farm,true);return repo.get(farm,id);}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Sale> list(UUID farm,int page,int size) {guard.authorize(farm,true);return repo.list(farm,page,size);}
    private static Long planVersion(Map<UUID,LinkedPlanItem> linked,UUID cattle,UUID item) {
        if(item==null)return null;
        var row=linked.get(item);
        if(row==null||!row.cattleId().equals(cattle))throw new OperationsNotFoundException();
        available(List.of("PLANNED","PARTIALLY_SOLD").contains(row.status())
                &&List.of("PLANNED","READY").contains(row.preparationStatus()),"Linked plan item is not available for sale");
        return row.version();
    }
    /**
     * A ticket's cows sold another way (a plain sale): they leave its Cân & giao bò; a ticket that this sale ended has
     * its run called off.
     */
    private void followRun(UUID farm,UUID plan,UUID actor,List<UUID> sold) {
        weighs.of(farm,plan).ifPresent(task->{
            if(!List.of("PLANNED","PARTIALLY_SOLD").contains(plans.get(farm,plan).status()))
                run.callOff(farm,task.workTaskId(),actor,"Bò của phiếu đã bán");
            else for(UUID cow:sold)run.drop(farm,task.workTaskId(),cow);
        });
    }
    private void validate(Object request) {valid(request!=null,"Request is required");valid(validator.validate(request).isEmpty(),"Invalid sale transaction request");}
    private static String trim(String value) {return value==null?null:value.trim();}
}
