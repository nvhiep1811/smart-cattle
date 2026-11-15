package com.smartcattle.core_service.domain.catalog.service;

import com.smartcattle.core_service.domain.catalog.api.CatalogChangePublisher;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartcattle.core_service.config.properties.BarnAreaProperties;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class CatalogService implements CatalogLookup {
    private final CatalogChangePublisher changes;
    private final FarmCommandGuard guard;
    private final CatalogRepository repo;
    private final BarnAreaProperties areaProperties;
    private final BarnSlotService slots;
    private final FarmSubscriptionAccess lifecycle;
    public BarnResponse barn(UUID farm,UUID id) { guard.authorize(farm,false); return repo.barn(farm,id); }
    public BatchResponse batch(UUID farm,UUID id) { guard.authorize(farm,false); return repo.batch(farm,id); }
    @Override public BarnResponse requireBarn(UUID farm,UUID id) { return barn(farm,id); }
    @Override public BatchResponse requireBatch(UUID farm,UUID id) { return batch(farm,id); }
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
        slots.checkLayout(farm,id,setup.layout(),setup.capacity());
        var result=repo.updateBarn(farm,id,name(r.name(),old.name()),setup.capacity(),status,
                r.description()==null?old.description():r.description(),setup.layout());
        slots.settle(farm,result);
        changes.barn(actor,result); return result;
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
        var result=repo.createBatch(farm,new CreateBatchRequest(r.name(),r.startDate(),r.expectedEndDate(),r.status()==null?BatchStatus.ACTIVE:r.status(),r.note()));
        changes.batch(actor,result); return result;
    }
    @Transactional
    public BatchResponse updateBatch(UUID farm,UUID id,UpdateBatchRequest r) {
        UUID actor=guard.lock(farm,true); var old=repo.batch(farm,id);
        lifecycle.requireWriteAdmission(farm);
        LocalDate start=r.startDate()==null?old.startDate():r.startDate(),end=r.expectedEndDate()==null?old.expectedEndDate():r.expectedEndDate();
        dates(start,end); BatchStatus status=r.status()==null?old.status():r.status();
        if(status==BatchStatus.COMPLETED && repo.activeBatchOccupancy(farm,id)>0)
            throw new AppException(ErrorCode.CONFLICT,"Active cattle prevent batch completion");
        if(!start.equals(old.startDate()) && repo.activeBatchOccupancy(farm,id)>0)
            throw new AppException(ErrorCode.CONFLICT,"Cannot change start date of an occupied batch");
        var result=repo.updateBatch(farm,id,name(r.name(),old.name()),start,end,status,r.note()==null?old.note():r.note());
        changes.batch(actor,result); return result;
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
