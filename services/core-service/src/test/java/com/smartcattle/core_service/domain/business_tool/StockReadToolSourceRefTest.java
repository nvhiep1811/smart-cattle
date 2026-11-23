package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItem;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StockReadToolSourceRefTest {

    @Test
    void emptyStockLedgerStillResolvesAndEmitsStockItemSourceRef() {
        StockService stock = mock(StockService.class);
        OperationsReadTools tools = new OperationsReadTools(null, null, null, null, null, null, null, stock);

        UUID farmId = UUID.randomUUID();
        UUID requestedId = UUID.randomUUID();
        UUID stockItemId = UUID.randomUUID();
        StockItem item = new StockItem(
                stockItemId, farmId, StockItemKind.FEED, requestedId, "Hay", "ACTIVE", "kg",
                BigDecimal.TEN, BigDecimal.ONE, false, false, 0L, 0L, Instant.now(), UUID.randomUUID(), Instant.now());

        when(stock.ledgerByAnyId(farmId, requestedId, 0, 10)).thenReturn(PageResponse.of(List.of(), 0, 10, 0));
        when(stock.getByAnyId(farmId, requestedId)).thenReturn(item);

        BusinessReadOperations.Result result = tools.execute(
                farmId, new ReadArguments("stock.ledger", requestedId.toString(), null, null, null, null, null, null));

        assertThat(result.sources()).containsExactly(new SourceRef("STOCK_ITEM", stockItemId));
        verify(stock).getByAnyId(farmId, requestedId);
    }
}
