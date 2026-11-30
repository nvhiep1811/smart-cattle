package com.smartcattle.core_service.domain.catalog.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.domain.catalog.service.CatalogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class CatalogController {
    private final CatalogService service;
    @PostMapping("/barns") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<BarnResponse> createBarn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@Valid @RequestBody CreateBarnRequest r) {
        return ok(service.createBarn(farm,r));
    }
    @GetMapping("/barns")
    public ApiResponse<PageResponse<BarnResponse>> barns(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return ok(service.barns(farm,page,size)); }
    @GetMapping("/barns/area-norms")
    public ApiResponse<List<AreaNorm>> areaNorms(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {
        return ok(service.areaNorms(farm));
    }
    @GetMapping("/barns/{id}")
    public ApiResponse<BarnResponse> barn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) { return ok(service.barn(farm,id)); }
    @PatchMapping("/barns/{id}")
    public ApiResponse<BarnResponse> updateBarn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @Valid @RequestBody UpdateBarnRequest r) { return ok(service.updateBarn(farm,id,r)); }
    @DeleteMapping("/barns/{id}")
    public ApiResponse<BarnResponse> deleteBarn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(service.deleteBarn(farm,id));
    }
    @PostMapping("/production-batches") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<BatchResponse> createBatch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@Valid @RequestBody CreateBatchRequest r) {
        return ok(service.createBatch(farm,r));
    }
    @GetMapping("/production-batches")
    public ApiResponse<PageResponse<BatchResponse>> batches(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return ok(service.batches(farm,page,size)); }
    @GetMapping("/production-batches/{id}")
    public ApiResponse<BatchResponse> batch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) { return ok(service.batch(farm,id)); }
    @PatchMapping("/production-batches/{id}")
    public ApiResponse<BatchResponse> updateBatch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @Valid @RequestBody UpdateBatchRequest r) { return ok(service.updateBatch(farm,id,r)); }
    /** One more barn for a running lot (a barn holds one lot, a lot may need several barns). */
    @PutMapping("/production-batches/{id}/barns/{barnId}")
    public ApiResponse<BatchResponse> addLotBarn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @PathVariable UUID barnId) { return ok(service.addLotBarn(farm,id,barnId)); }
    @DeleteMapping("/production-batches/{id}/barns/{barnId}")
    public ApiResponse<BatchResponse> removeLotBarn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @PathVariable UUID barnId) { return ok(service.removeLotBarn(farm,id,barnId)); }
    private static <T> ApiResponse<T> ok(T data) { return ApiResponse.success("SUCCESS","Operation completed successfully",data); }
}
