package com.smartcattle.core_service.domain.operations.stock;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.ActivateStockRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockAdjustmentRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItem;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockLedgerEntry;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockQuantityRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.ThresholdPatchRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class StockController {
    private final StockService service;

    @PostMapping("/stock-items/activate")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "stock_activate:", actorScoped = true)
    public ApiResponse<StockItem> activate(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ActivateStockRequest request) {
        return ok(service.activate(farm, key, request));
    }

    @PatchMapping("/stock-items/{itemKind}/{itemId}/threshold")
    @RateLimit(limit = 30, keyPrefix = "stock_threshold:", actorScoped = true)
    public ApiResponse<StockItem> updateThreshold(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ThresholdPatchRequest request) {
        return ok(service.updateThreshold(farm, itemKind, itemId, key, request));
    }

    @PostMapping("/stock-items/{itemKind}/{itemId}/receipt")
    @RateLimit(limit = 30, keyPrefix = "stock_receipt:", actorScoped = true)
    public ApiResponse<StockItem> receipt(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody StockQuantityRequest request) {
        return ok(service.receipt(farm, itemKind, itemId, key, request));
    }

    @PostMapping("/stock-items/{itemKind}/{itemId}/adjust")
    @RateLimit(limit = 30, keyPrefix = "stock_adjust:", actorScoped = true)
    public ApiResponse<StockItem> adjust(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody StockAdjustmentRequest request) {
        return ok(service.adjust(farm, itemKind, itemId, key, request));
    }

    @PostMapping("/stock-items/{itemKind}/{itemId}/wastage")
    @RateLimit(limit = 30, keyPrefix = "stock_wastage:", actorScoped = true)
    public ApiResponse<StockItem> wastage(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody StockQuantityRequest request) {
        return ok(service.wastage(farm, itemKind, itemId, key, request));
    }

    @PostMapping("/stock-items/{itemKind}/{itemId}/physical-return")
    @RateLimit(limit = 30, keyPrefix = "stock_physical_return:", actorScoped = true)
    public ApiResponse<StockItem> physicalReturn(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody StockQuantityRequest request) {
        return ok(service.physicalReturn(farm, itemKind, itemId, key, request));
    }

    @GetMapping("/stock-items")
    @RateLimit(limit = 60, keyPrefix = "stock_list:", actorScoped = true)
    public ApiResponse<PageResponse<StockItem>> list(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(required = false) StockItemKind itemKind,
            @RequestParam(required = false) Boolean lowStockOnly,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ok(service.list(farm, itemKind, lowStockOnly, search, page, size));
    }

    @GetMapping("/stock-items/{itemKind}/{itemId}")
    @RateLimit(limit = 60, keyPrefix = "stock_get:", actorScoped = true)
    public ApiResponse<StockItem> get(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId) {
        return ok(service.get(farm, itemKind, itemId));
    }

    @GetMapping("/stock-items/{idOrItemId}")
    @RateLimit(limit = 60, keyPrefix = "stock_get:", actorScoped = true)
    public ApiResponse<StockItem> getByAnyId(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID idOrItemId) {
        return ok(service.getByAnyId(farm, idOrItemId));
    }

    @GetMapping("/stock-items/{itemKind}/{itemId}/ledger")
    @RateLimit(limit = 60, keyPrefix = "stock_ledger:", actorScoped = true)
    public ApiResponse<PageResponse<StockLedgerEntry>> ledger(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable StockItemKind itemKind,
            @PathVariable UUID itemId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ok(service.ledger(farm, itemKind, itemId, page, size));
    }

    @GetMapping("/stock-items/{idOrItemId}/ledger")
    @RateLimit(limit = 60, keyPrefix = "stock_ledger:", actorScoped = true)
    public ApiResponse<PageResponse<StockLedgerEntry>> ledgerByAnyId(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID idOrItemId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ok(service.ledgerByAnyId(farm, idOrItemId, page, size));
    }

    private static <T> ApiResponse<T> ok(T data) {
        return ApiResponse.success("SUCCESS", "Operation completed successfully", data);
    }
}
