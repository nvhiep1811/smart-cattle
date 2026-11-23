package com.smartcattle.core_service.domain.operations.inventory;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRecord;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRequest;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.StockItem;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
public class InventoryController {
    private final InventoryService service;
    @GetMapping("/inventory")
    public ApiResponse<List<StockItem>> stock(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {return ok(service.stock(farm));}
    @PostMapping("/inventory/movements") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<MovementRecord> book(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MovementRequest r) {return ok(service.book(farm,key,r));}
    @GetMapping("/inventory/movements")
    public ApiResponse<PageResponse<MovementRecord>> movements(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam ItemKind kind,@RequestParam UUID itemId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.movements(farm,kind,itemId,page,size));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
