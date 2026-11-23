package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.dialogue.AgentReadTools;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.read.BusinessReadService;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.business_tool.read.FarmReportReadTools;
import com.smartcattle.core_service.domain.business_tool.read.CatalogReadTools;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleFilter;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.cattle.service.CattleReadService;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;
import com.fasterxml.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentReadToolsTest {
    @Test void freshCattleReadStripsFinancialAndPrivateFieldsBeforePersistence() throws Exception {
        UUID farm = UUID.randomUUID(), id = UUID.randomUUID();
        when(cattleReads.get(farm, id)).thenReturn(new CattleResponse(id, farm, "COW-1", "Brahman", null,
                null, null, null, null, null, "private", null, null, BigDecimal.TEN,
                null, null, null, null, null));
        var result = tools.execute(farm, new AgentIntent("cattle.get", id.toString(), null));
        var data = JsonMapper.builder().build().valueToTree(result.data());
        assertThat(data.has("purchasePrice")).isFalse();
        assertThat(data.has("note")).isFalse();
        assertThat(data.path("code").asString()).isEqualTo("COW-1");
        var historyJson = new ObjectMapper();
        assertThat(historyJson.readTree(historyJson.writeValueAsBytes(result.data())).path("code").asText()).isEqualTo("COW-1");
    }
    private final CattleService cattle = mock(CattleService.class);
    // cattle.get / cattle.list read through the role-aware CattleReadService, as REST does.
    private final CattleReadService cattleReads = mock(CattleReadService.class);
    private final AgentReadTools tools = new AgentReadTools(new BusinessReadService(cattle, cattleReads, mock(OperationsReadTools.class),
            mock(FarmReportReadTools.class), mock(CatalogReadTools.class)), new BusinessToolOutputPolicy(JsonMapper.builder().build()));

    @Test
    void modelCannotSelectMutationOrUnknownTool() {
        UUID farm = UUID.randomUUID();
        for (String name : List.of("cattle.delete", "expense.create", "getClass", "cattle.get ")) {
            assertThatThrownBy(() -> tools.execute(farm, new AgentIntent(name, UUID.randomUUID().toString(), null)))
                    .isInstanceOf(AppException.class);
        }
        verifyNoInteractions(cattle);
    }

    @Test
    void lookupPassesOnlySelectedFarmAndValidatedCattleId() {
        UUID farm = UUID.randomUUID();
        UUID cattleId = UUID.randomUUID();
        CattleResponse response = new CattleResponse(cattleId, farm, "SC-01", "Brahman", null,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        when(cattleReads.get(farm, cattleId)).thenReturn(response);

        BusinessReadOperations.Result result = tools.execute(farm, new AgentIntent("cattle.get", cattleId.toString(), null));
        assertThat(JsonMapper.builder().build().valueToTree(result.data()).path("id").asString()).isEqualTo(cattleId.toString());
        assertThat(result.toolName()).isEqualTo("cattle.get");
        assertThatThrownBy(() -> tools.execute(farm, new AgentIntent("cattle.get", "not-a-uuid", null)))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tools.execute(farm, new AgentIntent("cattle.get", cattleId.toString(), "other")))
                .isInstanceOf(AppException.class);
    }

    @Test
    void listUsesBoundedExistingFarmQuery() {
        UUID farm = UUID.randomUUID();
        PageResponse<CattleResponse> page = PageResponse.of(List.of(), 0, 10, 0);
        when(cattleReads.list(eq(farm), any(CattleFilter.class), eq(0), eq(10))).thenReturn(page);

        BusinessReadOperations.Result result = tools.execute(farm, new AgentIntent("cattle.list", null, "Brahman"));
        assertThat(JsonMapper.builder().build().valueToTree(result.data()).path("items").isEmpty()).isTrue();
        assertThatThrownBy(() -> tools.execute(farm, new AgentIntent("cattle.list", null, " ")))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tools.execute(farm, new AgentIntent("cattle.list", null, "x".repeat(81))))
                .isInstanceOf(AppException.class);
    }

    @Test
    void nonReadModeCannotInvokeReadToolEvenIfPlannerMislabelsIt() {
        UUID farm = UUID.randomUUID();
        AgentIntent forged = new AgentIntent(ReplyKind.ADVICE, "cattle.get",
                UUID.randomUUID().toString(), null, null, null, null, null);
        assertThatThrownBy(() -> tools.execute(farm, forged)).isInstanceOf(AppException.class);
        verifyNoInteractions(cattle);
    }

    @Test
    void cattleSnapshotsCarryEveryReturnedSourceForCurrentVisibilityChecks() {
        UUID farm = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID growthId = UUID.randomUUID();
        CattleResponse response = new CattleResponse(id, farm, "SC-01", "Brahman", null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        when(cattleReads.get(farm, id)).thenReturn(response);
        when(cattleReads.list(eq(farm), any(CattleFilter.class), eq(0), eq(10)))
                .thenReturn(PageResponse.of(List.of(response), 0, 10, 1));
        when(cattle.latestGrowth(farm, id, 0, 10)).thenReturn(PageResponse.of(
                List.of(new GrowthResponse(growthId, id, null, null, null, null, null)), 0, 10, 1));
        assertThat(tools.execute(farm, new AgentIntent("cattle.get", id.toString(), null)).sources())
                .containsExactly(new SourceRef("CATTLE", id));
        assertThat(tools.execute(farm, new AgentIntent("cattle.list", null, "Brahman")).sources())
                .containsExactly(new SourceRef("CATTLE", id));
        assertThat(tools.execute(farm, new AgentIntent("cattle.growth", id.toString(), null)).sources())
                .containsExactly(new SourceRef("GROWTH_RECORD", growthId));
    }
}
