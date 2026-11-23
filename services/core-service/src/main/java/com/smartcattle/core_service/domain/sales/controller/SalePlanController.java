package com.smartcattle.core_service.domain.sales.controller;

import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighTask;
import com.smartcattle.core_service.domain.sales.service.SaleWeighService;
import com.smartcattle.core_service.domain.sales.service.SaleDeliveryService;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.DeliverRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Delivery;
import com.smartcattle.core_service.domain.sales.service.SalePlanService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.*;

@RestController
@RequestMapping("/sale-plans")
@RequiredArgsConstructor
public class SalePlanController {
    private final SalePlanService service;
    private final SaleWeighService weighs;
    private final SaleDeliveryService deliveries;
    /** The delivery a handed-in run belongs to, found by the run's task (owner). */
    @GetMapping("/delivery")
    public ApiResponse<Delivery> deliveryOfTask(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam UUID workTaskId) {
        return ok(deliveries.ofTask(farm,workTaskId));
    }
    /** A lot's cows for a new ticket, each with its clearance at the buyer's time (owner). */
    @GetMapping("/candidates")
    public ApiResponse<java.util.List<com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Candidate>> candidates(
            @RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam UUID productionBatchId,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) java.time.LocalDateTime at) {
        return ok(deliveries.candidates(farm,productionBatchId,at));
    }
    /** The ticket's Cân & giao bò as it stands: each cow, its full readings and the tạm tính (owner). */
    @GetMapping("/{id}/delivery")
    public ApiResponse<Delivery> delivery(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(deliveries.get(farm,id));
    }
    /** Xác nhận đã giao: readings into the record, then the cows on the truck sold (owner). */
    @PostMapping("/{id}/deliveries") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Delivery> deliver(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody DeliverRequest request) {
        return ok(deliveries.deliver(farm,id,key,request));
    }
    @PostMapping("/{id}/weigh-task") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WeighTask> giveWeigh(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody WeighRequest request) {
        return ok(weighs.give(farm,id,key,request));
    }
    @GetMapping("/{id}/weigh-task")
    public ApiResponse<WeighTask> weigh(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(weighs.get(farm,id));
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Plan> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CreateRequest request) {
        return ok(service.create(farm,key,request));
    }
    @GetMapping
    public ApiResponse<PageResponse<Header>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(service.list(farm,page,size));
    }
    @GetMapping("/{id}")
    public ApiResponse<Plan> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(service.get(farm,id));
    }
    @PutMapping("/{id}")
    public ApiResponse<Plan> update(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody UpdateRequest request) {
        return ok(service.update(farm,id,key,request));
    }
    @PutMapping("/{id}/items")
    public ApiResponse<Plan> replaceItems(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ReplaceItemsRequest request) {
        return ok(service.replaceItems(farm,id,key,request));
    }
    @PostMapping("/{id}/cancel")
    public ApiResponse<Plan> cancel(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CancelRequest request) {
        return ok(service.cancel(farm,id,key,request));
    }
    @PostMapping("/{id}/close")
    public ApiResponse<Plan> close(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CloseRequest request) {
        return ok(service.close(farm,id,key,request));
    }
    private static <T> ApiResponse<T> ok(T result) {return ApiResponse.success("SUCCESS","Operation completed successfully",result);}
}
