package com.smartcattle.core_service.domain.catalog.service;

import com.smartcattle.core_service.domain.catalog.api.CatalogChangePublisher;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class CatalogService implements CatalogLookup {
    private final CatalogChangePublisher changes;
    private final FarmCommandGuard guard;
    private final CatalogRepository repo;
    public BarnResponse barn(UUID farm,UUID id) { guard.authorize(farm,false); return repo.barn(farm,id); }
    public BatchResponse batch(UUID farm,UUID id) { guard.authorize(farm,false); return repo.batch(farm,id); }
    @Override public BarnResponse requireBarn(UUID farm,UUID id) { return barn(farm,id); }
    @Override public BatchResponse requireBatch(UUID farm,UUID id) { return batch(farm,id); }
    public PageResponse<BarnResponse> barns(UUID farm,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); return repo.barns(farm,page,size);
    }
    public PageResponse<BatchResponse> batches(UUID farm,int page,int size) {
        guard.authorize(farm,false); PageResponse.validate(page,size); return repo.batches(farm,page,size);
    }
    @Transactional
    public BarnResponse createBarn(UUID farm,CreateBarnRequest r) {
        UUID actor=guard.lock(farm,true);
        var result=repo.createBarn(farm,new CreateBarnRequest(r.name(),r.capacity(),r.status()==null?BarnStatus.ACTIVE:r.status(),r.description()));
        changes.barn(actor,result); return result;
    }
    @Transactional
    public BarnResponse updateBarn(UUID farm,UUID id,UpdateBarnRequest r) {
        UUID actor=guard.lock(farm,true); var old=repo.barn(farm,id);
        int capacity=r.capacity()==null?old.capacity():r.capacity();
        BarnStatus status=r.status()==null?old.status():r.status();
        if(capacity<old.occupancy() || (status==BarnStatus.INACTIVE && old.occupancy()>0))
            throw new AppException(ErrorCode.CONFLICT,"Active occupancy prevents this barn change");
        var result=repo.updateBarn(farm,id,name(r.name(),old.name()),capacity,status,r.description()==null?old.description():r.description());
        changes.barn(actor,result); return result;
    }
    @Transactional
    public BatchResponse createBatch(UUID farm,CreateBatchRequest r) {
        UUID actor=guard.lock(farm,true); dates(r.startDate(),r.expectedEndDate());
        var result=repo.createBatch(farm,new CreateBatchRequest(r.name(),r.startDate(),r.expectedEndDate(),r.status()==null?BatchStatus.ACTIVE:r.status(),r.note()));
        changes.batch(actor,result); return result;
    }
    @Transactional
    public BatchResponse updateBatch(UUID farm,UUID id,UpdateBatchRequest r) {
        UUID actor=guard.lock(farm,true); var old=repo.batch(farm,id);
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
