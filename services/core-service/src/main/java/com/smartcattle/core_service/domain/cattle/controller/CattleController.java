package com.smartcattle.core_service.domain.cattle.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.*;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.cattle.service.CattleReadService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/cattle")
@RequiredArgsConstructor
public class CattleController {
    private final CattleService service;
    private final CattleReadService reads;
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CattleResponse> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CreateCattleRequest r) {
        return ok(service.create(farm,key,r));
    }
    @GetMapping
    public ApiResponse<PageResponse<CattleResponse>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) String code,@RequestParam(required=false) String search,
            @RequestParam(required=false) UUID barnId,@RequestParam(required=false) UUID productionBatchId,
            @RequestParam(required=false) Status status,@RequestParam(required=false) String breed,
            @RequestParam(required=false) Integer minAgeMonths,@RequestParam(required=false) Integer maxAgeMonths) {
        return ok(reads.list(farm,new CattleFilter(code,search,barnId,productionBatchId,status,breed,minAgeMonths,maxAgeMonths),page,size));
    }
    @GetMapping("/{id}")
    public ApiResponse<CattleResponse> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) { return ok(reads.get(farm,id)); }
    @PatchMapping("/{id}")
    public ApiResponse<CattleResponse> update(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody UpdateCattleRequest r) {
        return ok(service.update(farm,id,key,r));
    }
    @DeleteMapping("/{id}")
    public ApiResponse<CattleResponse> delete(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key) { return ok(service.delete(farm,id,key)); }
    @PostMapping("/movements") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<MovementResponse>> moveGroup(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key, @Valid @RequestBody GroupMovementRequest r) {
        return ok(service.moveGroup(farm, key, r));
    }
    @PostMapping("/{id}/movements") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<MovementResponse> move(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MovementRequest r) {
        return ok(service.move(farm,id,key,r));
    }
    @PostMapping("/{id}/growth-records") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<GrowthResponse> addGrowth(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody GrowthRequest r) {
        return ok(service.addGrowth(farm,id,key,r));
    }
    @GetMapping("/{id}/growth-records")
    public ApiResponse<PageResponse<GrowthResponse>> growth(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return ok(service.growth(farm,id,page,size)); }
    @GetMapping("/{id}/history")
    public ApiResponse<PageResponse<HistoryResponse>> history(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(required=false) HistoryType type,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(reads.history(farm,id,type,page,size));
    }
    @Deprecated
    @PostMapping("/{id}/intake")
    public ApiResponse<Void> legacyIntake(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        service.legacyIntake(farm,id); return ok(null);
    }
    private static <T> ApiResponse<T> ok(T data) { return ApiResponse.success("SUCCESS","Operation completed successfully",data); }
}
