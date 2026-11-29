package com.smartcattle.core_service.domain.business_tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.StockItem;
import com.smartcattle.core_service.domain.operations.inventory.InventoryService;
import com.smartcattle.core_service.domain.operations.stock.StockService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A farm keeping its stock in Kho (inventory movements), not the tracked ledger, answers "kho còn bao nhiêu" from Kho. */
class FarmStockReadToolTest {
    private final UUID farm = UUID.randomUUID(), feed = UUID.randomUUID(), drug = UUID.randomUUID();
    private final StockService ledger = mock(StockService.class);
    private final InventoryService kho = mock(InventoryService.class);
    private final TenantContext tenant = mock(TenantContext.class);
    private final OperationsReadTools tools = new OperationsReadTools(null, null, null, null, null, null, null, ledger);

    FarmStockReadToolTest() {
        tools.usePlanDays(null, tenant, null);
        tools.useInventory(kho);
        when(ledger.list(eq(farm), any(), any(), any(), eq(0), eq(10))).thenReturn(PageResponse.of(List.of(), 0, 10, 0));
        when(kho.stock(farm)).thenReturn(List.of(
                new StockItem(ItemKind.FEED, feed, "Cám hỗn hợp tăng trọng", "bao", new BigDecimal("25"), null, new BigDecimal("120"),
                        null, null, List.of(), null, null, new BigDecimal("0"), null),
                new StockItem(ItemKind.MEDICATION, drug, "Vaccine LMLM", "lọ", null, null, new BigDecimal("3"),
                        null, null, List.of(), null, null, new BigDecimal("2"), null)));
    }

    @Test
    void anOwnerSeesKhoAndASearchNarrowsIt() {
        when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER);
        var result = tools.execute(farm, new ReadArguments("stock.list", null, "cám", null, null, null, null, null));
        @SuppressWarnings("unchecked")
        var items = ((PageResponse<Map<String, Object>>) result.data()).items();
        assertThat(items).hasSize(1);
        assertThat(items.getFirst()).containsEntry("itemName", "Cám hỗn hợp tăng trọng").containsEntry("unit", "bao")
                .containsEntry("onHandQuantity", new BigDecimal("120")).containsEntry("lowStock", false);
        assertThat(result.sources()).containsExactly(new SourceRef("FEED_TYPE", feed));
    }

    @Test
    void ownerInventoryFallbackIsNotAdvertisedAsATrackedStockRow() {
        when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER);
        var json = JsonMapper.builder().build();
        var policy = new BusinessToolOutputPolicy(json);
        var result = tools.execute(farm, new ReadArguments("stock.list", null, "cám", null, null, null, null, null));
        var row = json.valueToTree(policy.project(result).data()).at("/items/0");
        assertThat(row.path("sourceKind").asString()).isEqualTo("INVENTORY_BALANCE");
        assertThat(row.path("itemId").asString()).isEqualTo(feed.toString());
        assertThat(row.has("id")).isFalse();
    }

    @Test
    void aWorkerKeepsTheTrackedLedgerOnly() {
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        var result = tools.execute(farm, new ReadArguments("stock.list", null, null, null, null, null, null, null));
        assertThat(((PageResponse<?>) result.data()).items()).isEmpty();
        verify(kho, never()).stock(any());
    }
}
