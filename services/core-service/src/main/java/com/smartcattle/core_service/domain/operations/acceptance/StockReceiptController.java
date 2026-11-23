package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** What a Nhập kho task receives (owner only: the worker counts blind, without the ordered quantity). */
@RestController
@RequiredArgsConstructor
class StockReceiptController {
    private final FarmCommandGuard guard;
    private final StockReceipts receipts;

    record LineRequest(@NotNull ItemKind kind, @NotNull UUID itemId,
            @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @NotNull @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal unitPrice) {}

    record StockReceiptRequest(@NotNull @Size(min = 1, max = StockReceipts.MAX_LINES) List<@Valid @NotNull LineRequest> lines) {}

    @GetMapping("/work-tasks/{id}/stock-receipt")
    @Transactional(readOnly = true)
    public ApiResponse<List<StockReceipts.Line>> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        guard.authorize(farm, true);
        var lines = receipts.lines(farm, id);
        if (lines.isEmpty()) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
        return ApiResponse.success("SUCCESS", "Stock receipt", lines);
    }

    @PutMapping("/work-tasks/{id}/stock-receipt")
    @RateLimit(limit = 60, keyPrefix = "stock_receipt:", actorScoped = true)
    @Transactional
    public ApiResponse<List<StockReceipts.Line>> put(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id, @Valid @RequestBody StockReceiptRequest r) {
        guard.lock(farm, true);
        return ApiResponse.success("SUCCESS", "Stock receipt saved", receipts.put(farm, id, r.lines().stream()
                .map(l -> new StockReceipts.LineRequest(l.kind(), l.itemId(), l.quantity(), l.unitPrice())).toList()));
    }
}
