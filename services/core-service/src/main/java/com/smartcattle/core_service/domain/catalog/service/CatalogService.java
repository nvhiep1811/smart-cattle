package com.smartcattle.core_service.domain.catalog.service;

import com.smartcattle.core_service.domain.catalog.api.CatalogChangePublisher;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.api.LotBarnMovements;
import com.smartcattle.core_service.domain.catalog.api.LotCompletion;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.catalog.spi.LotCompletionEffects;
import com.smartcattle.core_service.domain.catalog.spi.LotPlacementEffects;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.smartcattle.core_service.config.properties.BarnAreaProperties;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly=true)
public class CatalogService implements CatalogLookup, LotCompletion, LotBarnMovements, com.smartcattle.core_service.domain.catalog.api.LotOpening {
    private final CatalogChangePublisher changes;
    private final FarmCommandGuard guard;
    private final CatalogRepository repo;
    private final BarnAreaProperties areaProperties;
    private final BarnSlotService slots;
    private final LotPlacementEffects placement;
    private final FarmSubscriptionAccess lifecycle;
    private final Optional<LotCompletionEffects> completionEffects;

    public CatalogService(CatalogChangePublisher changes, FarmCommandGuard guard, CatalogRepository repo,
            BarnAreaProperties areaProperties, BarnSlotService slots, LotPlacementEffects placement,
            FarmSubscriptionAccess lifecycle) {
        this(changes, guard, repo, areaProperties, slots, placement, lifecycle, Optional.empty());
    }

    @Autowired
    public CatalogService(CatalogChangePublisher changes, FarmCommandGuard guard, CatalogRepository repo,
            BarnAreaProperties areaProperties, BarnSlotService slots, LotPlacementEffects placement,
            FarmSubscriptionAccess lifecycle, Optional<LotCompletionEffects> completionEffects) {
        this.changes = changes;
        this.guard = guard;
        this.repo = repo;
        this.areaProperties = areaProperties;
        this.slots = slots;
        this.placement = placement;
        this.lifecycle = lifecycle;
        this.completionEffects = completionEffects == null ? Optional.empty() : completionEffects;
    }
    public BarnResponse barn(UUID farm,UUID id) { guard.authorize(farm,false); return repo.barn(farm,id); }
    public BatchResponse batch(UUID farm,UUID id) { guard.authorize(farm,false); return repo.batch(farm,id); }
    @Override public BarnResponse requireBarn(UUID farm,UUID id) { return barn(farm,id); }
    @Override public BatchResponse requireBatch(UUID farm,UUID id) { return batch(farm,id); }
    @Override public Optional<String> displayBarnName(UUID farm, UUID id) {
        guard.authorize(farm, false);
        return repo.displayBarnName(farm, id);
    }
    @Override public Optional<String> displayBatchName(UUID farm, UUID id) {
        guard.authorize(farm, false);
        return repo.displayBatchName(farm, id);
    }
    @Override public Optional<BatchResponse> runningLot(UUID farm,UUID barn) { guard.authorize(farm,false); return repo.runningLot(farm,barn); }
    @Override public List<NamedCandidate> matchingActiveBarns(UUID farm, String evidence) {
        guard.authorize(farm, false);
        return repo.matchingActiveBarns(farm, evidence);
    }
    @Override public List<NamedCandidate> matchingActiveBatches(UUID farm, String evidence) {
        guard.authorize(farm, false);
        return repo.matchingActiveBatches(farm, evidence);
    }
    public PageResponse<BarnResponse> barns(UUID farm,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); return repo.barns(farm,page,size);
    }
    public PageResponse<BatchResponse> batches(UUID farm,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); return repo.batches(farm,page,size);
    }
    @Transactional
    public BarnResponse createBarn(UUID farm,CreateBarnRequest r) {
        UUID actor=guard.lock(farm,true);
        lifecycle.requireWriteAdmission(farm);
        var setup=setup(r.capacity(),r.layout()==null?BarnLayout.GROUP_DEFAULT:r.layout());
        var result=repo.createBarn(farm,r.name(),setup.capacity(),r.status()==null?BarnStatus.ACTIVE:r.status(),r.description(),setup.layout());
        changes.barn(actor,result); return result;
    }
    @Transactional
    public BarnResponse updateBarn(UUID farm,UUID id,UpdateBarnRequest r) {
        UUID actor=guard.lock(farm,true); var old=repo.barn(farm,id);
        lifecycle.requireWriteAdmission(farm);
        BarnLayout layout=r.layout()==null?old.layout():r.layout();
        // A new slotted layout derives its capacity; otherwise an omitted capacity keeps the current one.
        Integer requested=r.capacity()!=null?r.capacity()
                :r.layout()!=null&&r.layout().layoutType()!=BarnLayoutType.GROUP?null:Integer.valueOf(old.capacity());
        var setup=setup(requested,layout);
        BarnStatus status=r.status()==null?old.status():r.status();
        if(setup.capacity()<old.occupancy() || (status==BarnStatus.INACTIVE && old.occupancy()>0))
            throw new AppException(ErrorCode.CONFLICT,"Active occupancy prevents this barn change");
        if(setup.layout().purpose()==BarnPurpose.ISOLATION && repo.runningLot(farm,id).isPresent())
            throw new AppException(ErrorCode.CONFLICT,"A barn with a running lot cannot become an isolation barn");
        slots.checkLayout(farm,id,setup.layout(),setup.capacity());
        var result=repo.updateBarn(farm,id,name(r.name(),old.name()),setup.capacity(),status,
                r.description()==null?old.description():r.description(),setup.layout());
        slots.settle(farm,result);
        changes.barn(actor,result); return result;
    }
    /**
     * Owner only: removes a barn created by mistake. One that ever held cattle or anything else keeps its history,
     * so it is refused (409) and can be set INACTIVE instead.
     */
    @Transactional
    public BarnResponse deleteBarn(UUID farm,UUID id) {
        UUID actor=guard.lock(farm,true); var old=repo.barn(farm,id);
        if(old.occupancy()>0 || repo.barnInUse(farm,id))
            throw new AppException(ErrorCode.CONFLICT,"Only an unused barn can be deleted; set it INACTIVE instead");
        repo.deleteBarn(farm,id);
        changes.deletedBarn(farm,actor,id); return old;
    }
    /** Owners and field workers read the suggested area per head, in purpose order. */
    public List<AreaNorm> areaNorms(UUID farm) {
        guard.authorize(farm,false);
        return Arrays.stream(BarnPurpose.values()).map(p->new AreaNorm(p,areaProperties.areaPerHead().get(p))).toList();
    }
    private record Setup(int capacity,BarnLayout layout) { }
    /** Group housing keeps the entered capacity; tie-stall and pen barns hold rowCount × slotsPerRow. */
    private static Setup setup(Integer capacity,BarnLayout l) {
        if((l.lengthM()==null)!=(l.widthM()==null)) throw new AppException(ErrorCode.INVALID_INPUT,"lengthM and widthM go together");
        if(l.layoutType()==BarnLayoutType.GROUP) {
            if(l.rowCount()!=null||l.slotsPerRow()!=null) throw new AppException(ErrorCode.INVALID_INPUT,"Group housing has no rows or slots");
            if(capacity==null) throw new AppException(ErrorCode.INVALID_INPUT,"capacity is required for group housing");
            return new Setup(capacity,l);
        }
        if(l.rowCount()==null||l.slotsPerRow()==null) throw new AppException(ErrorCode.INVALID_INPUT,"rowCount and slotsPerRow are required");
        int slots=l.rowCount()*l.slotsPerRow();
        if(capacity!=null&&capacity!=slots) throw new AppException(ErrorCode.INVALID_INPUT,"capacity must equal rowCount × slotsPerRow");
        return new Setup(slots,l);
    }
    @Transactional
    public BatchResponse createBatch(UUID farm,CreateBatchRequest r) {
        UUID actor=guard.lock(farm,true); dates(r.startDate(),r.expectedEndDate());
        lifecycle.requireWriteAdmission(farm);
        BatchStatus status=r.status()==null?BatchStatus.ACTIVE:r.status();
        if(r.barnId()!=null) placeable(farm,null,r.barnId(),status);
        var result=repo.createBatch(farm,new CreateBatchRequest(r.name(),r.startDate(),r.expectedEndDate(),status,r.note(),r.barnId()));
        if(r.barnId()!=null && status==BatchStatus.ACTIVE) placement.placed(farm,actor,result.id(),r.barnId());
        changes.batch(actor,result); return result;
    }
    @Override
    @Transactional
    public UUID open(UUID farm,String name,LocalDate startDate,UUID barn) {
        return createBatch(farm,new CreateBatchRequest(name,startDate,null,BatchStatus.ACTIVE,null,barn)).id();
    }
    @Override
    @Transactional
    public void addBarn(UUID farm,UUID lot,UUID barn) { addLotBarn(farm,lot,barn); }
    @Override
    @Transactional
    public UUID openBarn(UUID farm,String name,int capacity) {
        return createBarn(farm,new CreateBarnRequest(name,capacity,BarnStatus.ACTIVE,null,null)).id();
    }
    @Transactional
    public BatchResponse updateBatch(UUID farm,UUID id,UpdateBatchRequest r) {
        UUID actor=guard.lock(farm,true); var old=repo.batch(farm,id);
        lifecycle.requireWriteAdmission(farm);
        LocalDate start=r.startDate()==null?old.startDate():r.startDate(),end=r.expectedEndDate()==null?old.expectedEndDate():r.expectedEndDate();
        dates(start,end); BatchStatus status=r.status()==null?old.status():r.status();
        if(status==BatchStatus.COMPLETED && repo.activeBatchOccupancy(farm,id)>0)
            throw new AppException(ErrorCode.CONFLICT,"Active cattle prevent batch completion");
        boolean completing=status==BatchStatus.COMPLETED && old.status()!=BatchStatus.COMPLETED;
        if(completing && repo.hasOpenSalePlan(farm,id))
            throw new AppException(ErrorCode.CONFLICT,"An open sale plan prevents batch completion");
        if(!start.equals(old.startDate()) && repo.activeBatchOccupancy(farm,id)>0)
            throw new AppException(ErrorCode.CONFLICT,"Cannot change start date of an occupied batch");
        UUID barn=r.barnId()==null?old.barnId():r.barnId();
        boolean moved=!java.util.Objects.equals(barn,old.barnId());
        if(moved && old.barnId()!=null && repo.activeBatchOccupancy(farm,id)>0)
            throw new AppException(ErrorCode.CONFLICT,"A lot with animals stays in its barn");
        if(barn!=null && (moved || (status==BatchStatus.ACTIVE && old.status()!=BatchStatus.ACTIVE))) placeable(farm,id,barn,status);
        var result=repo.updateBatch(farm,id,name(r.name(),old.name()),start,end,status,r.note()==null?old.note():r.note(),barn);
        if(barn!=null && moved && status==BatchStatus.ACTIVE) placement.placed(farm,actor,id,barn);
        if(completing) completionEffects.ifPresent(effects->effects.completed(farm,id));
        changes.batch(actor,result); return result;
    }
    /**
     * Owner only: removes a lot created by mistake. One that ever held cattle, feed logs, expenses, sale plans,
     * documents, FCR closes or non-cancelled work keeps its history, so it is refused (409) and can be completed instead.
     */
    @Transactional
    public BatchResponse deleteBatch(UUID farm,UUID id) {
        UUID actor=guard.lock(farm,true);
        lifecycle.requireWriteAdmission(farm);
        var old=repo.batch(farm,id);
        if(repo.activeBatchOccupancy(farm,id)>0 || repo.batchInUse(farm,id))
            throw new AppException(ErrorCode.CONFLICT,"Only an unused lot can be deleted; complete it instead");
        repo.deleteBatch(farm,id);
        changes.deletedBatch(farm,actor,id); return old;
    }
    /**
     * A running lot takes one more barn when its barn is too small: one in use, not for isolation, with no running lot
     * (a barn holds one lot). Animals standing there join the lot.
     */
    @Transactional
    public BatchResponse addLotBarn(UUID farm,UUID lot,UUID barnId) {
        UUID actor=guard.lock(farm,true);
        lifecycle.requireWriteAdmission(farm);
        var old=repo.batch(farm,lot);
        if(old.status()!=BatchStatus.ACTIVE) throw new AppException(ErrorCode.CONFLICT,"Only a running lot takes a barn");
        if(old.barnIds().contains(barnId)) return old;
        var barn=repo.barn(farm,barnId);
        if(barn.layout()!=null && barn.layout().purpose()==BarnPurpose.ISOLATION)
            throw new AppException(ErrorCode.INVALID_INPUT,"An isolation barn holds no lot");
        if(barn.status()!=BarnStatus.ACTIVE) throw new AppException(ErrorCode.CONFLICT,"The barn is not in use");
        if(repo.runningLot(farm,barnId).isPresent()) throw new AppException(ErrorCode.CONFLICT,"The barn already has a running lot");
        addBarnToLot(farm,old,barnId);
        placement.placed(farm,actor,lot,barnId);
        var result=repo.batch(farm,lot); changes.batch(actor,result); return result;
    }
    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void claimVacantBarn(UUID farm, UUID lot, UUID barn, UUID actor) {
        var current = repo.batch(farm, lot);
        if (current.status() != BatchStatus.ACTIVE)
            throw new AppException(ErrorCode.CONFLICT, "Only a running lot takes a barn");
        addBarnToLot(farm, current, barn);
        changes.batch(actor, repo.batch(farm, lot));
    }

    private void addBarnToLot(UUID farm, BatchResponse current, UUID barn) {
        if (current.barnId() == null)
            repo.updateBatch(farm, current.id(), current.name(), current.startDate(), current.expectedEndDate(),
                    current.status(), current.note(), barn);
        else repo.addLotBarn(farm, current.id(), barn);
    }

    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void releaseAfterDeparture(UUID farm, UUID lot, UUID barn, UUID actor) {
        if (lot == null || barn == null) return;
        var current = repo.batch(farm, lot);
        if (current.status() != BatchStatus.ACTIVE || current.barnIds().size() < 2 || !current.barnIds().contains(barn)
                || repo.lotAnimalsIn(farm, lot, barn) > 0 || !repo.hasOccupiedLotBarnElsewhere(farm, lot, barn)) return;
        repo.removeLotBarn(farm, lot, barn);
        changes.batch(actor, repo.batch(farm, lot));
    }

    /** A barn the running lot no longer uses: none of its animals stand there, and the lot keeps at least one barn. */
    @Transactional
    public BatchResponse removeLotBarn(UUID farm,UUID lot,UUID barnId) {
        UUID actor=guard.lock(farm,true);
        lifecycle.requireWriteAdmission(farm);
        var old=repo.batch(farm,lot);
        if(!old.barnIds().contains(barnId)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND,"The lot is not in this barn");
        if(old.barnIds().size()<2) throw new AppException(ErrorCode.CONFLICT,"A running lot keeps one barn");
        if(repo.lotAnimalsIn(farm,lot,barnId)>0) throw new AppException(ErrorCode.CONFLICT,"Move the lot's animals out of the barn first");
        repo.removeLotBarn(farm,lot,barnId);
        var result=repo.batch(farm,lot); changes.batch(actor,result); return result;
    }
    /** Its last cow sold or exited, a running lot ends with it. Caller holds the farm lock. */
    @Override @Transactional(propagation=Propagation.MANDATORY)
    public boolean completeIfEmpty(UUID farm,UUID lot,UUID actor) {
        var old=repo.batch(farm,lot);
        if(old.status()!=BatchStatus.ACTIVE || repo.activeBatchOccupancy(farm,lot)>0) return false;
        changes.batch(actor,repo.updateBatch(farm,lot,old.name(),old.startDate(),old.expectedEndDate(),BatchStatus.COMPLETED,old.note(),old.barnId()));
        return true;
    }
    /** A running lot needs a barn of its own that is not for isolation, and all its animals already there. */
    private void placeable(UUID farm,UUID lot,UUID barnId,BatchStatus status) {
        var barn=repo.barn(farm,barnId);
        if(barn.layout()!=null && barn.layout().purpose()==BarnPurpose.ISOLATION)
            throw new AppException(ErrorCode.INVALID_INPUT,"An isolation barn holds no lot");
        if(status!=BatchStatus.ACTIVE) return;
        var running=repo.runningLot(farm,barnId);
        if(running.isPresent() && !running.get().id().equals(lot))
            throw new AppException(ErrorCode.CONFLICT,"The barn already has a running lot");
        if(lot!=null && repo.animalsElsewhere(farm,lot,barnId)>0)
            throw new AppException(ErrorCode.CONFLICT,"Move the lot's animals into the barn first");
    }
    public static String name(String incoming,String fallback) {
        if(incoming==null) return fallback;
        if(incoming.isBlank()) throw new AppException(ErrorCode.INVALID_INPUT);
        return incoming.trim();
    }
    private static void dates(LocalDate start,LocalDate end) {
        if(end!=null && end.isBefore(start)) throw new AppException(ErrorCode.INVALID_INPUT,"End date must not precede start date");
    }
}
