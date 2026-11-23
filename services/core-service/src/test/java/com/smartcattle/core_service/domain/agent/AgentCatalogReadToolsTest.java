package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.dialogue.AgentReadTools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.BusinessReadService;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.business_tool.read.FarmReportReadTools;
import com.smartcattle.core_service.domain.business_tool.read.CatalogReadTools;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchStatus;
import com.smartcattle.core_service.domain.catalog.service.CatalogService;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.cattle.service.CattleReadService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentCatalogReadToolsTest {
    private final CatalogService catalog = mock(CatalogService.class);
    private final AgentReadTools tools = new AgentReadTools(new BusinessReadService(mock(CattleService.class), mock(CattleReadService.class),
            mock(OperationsReadTools.class), mock(FarmReportReadTools.class), new CatalogReadTools(catalog)),
            new BusinessToolOutputPolicy(JsonMapper.builder().findAndAddModules().build()));
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void adviceReadAdapterPreservesArguments() {
        var advice = new AgentIntent(ReplyKind.ADVICE, "fcr.summary", UUID.randomUUID().toString(),
                null, "2026-01-01T00:00:00", "2026-02-01T00:00:00", null, null);
        assertThat(advice.asRead()).isEqualTo(new AgentIntent(ReplyKind.READ, "fcr.summary",
                advice.resourceId(), null, advice.from(), advice.to(), null, null));
        for (String tool : List.of("none", "cattle.delete", "payment.create")) {
            var invalid = new AgentIntent(ReplyKind.ADVICE, tool, null, null, null, null, null, null);
            assertThatThrownBy(invalid::asRead).isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> read("barn.list", null).asRead()).isInstanceOf(AppException.class);
    }

    @Test
    void catalogListCapsAtTenAndProjectsFields() {
        UUID farm = UUID.randomUUID();
        var barns = IntStream.range(0, 10).mapToObj(i -> new BarnResponse(UUID.randomUUID(), farm,
                "Barn " + i, 50, BarnStatus.ACTIVE, "PRIVATE_DESCRIPTION", 2,
                Instant.EPOCH, Instant.EPOCH)).toList();
        when(catalog.barns(farm, 0, 10)).thenReturn(PageResponse.of(barns, 0, 10, 12));
        var batches = IntStream.range(0, 10).mapToObj(i -> new BatchResponse(UUID.randomUUID(), farm,
                "Batch " + i, LocalDate.of(2026, 1, 1), null, BatchStatus.ACTIVE,
                "PRIVATE_NOTE", Instant.EPOCH, Instant.EPOCH)).toList();
        when(catalog.batches(farm, 0, 10)).thenReturn(PageResponse.of(batches, 0, 10, 12));
        for (String name : List.of("barn.list", "production_batch.list")) {
            assertThatCode(() -> tools.execute(farm, read(name, null))).doesNotThrowAnyException();
            var result = tools.execute(farm, read(name, null));
            var tree = json.valueToTree(result.data());
            assertThat(tree.path("items").size()).isEqualTo(10);
            assertThat(tree.at("/page/totalElements").asLong()).isEqualTo(12);
            assertThat(tree.at("/page/totalPages").asLong()).isEqualTo(2);
            assertThat(result.sources()).hasSize(10);
            assertThat(tree.toString()).doesNotContain("PRIVATE_", "farmId", "description", "note", "createdAt");
            assertThat(result.sources().getFirst().resourceType())
                    .isEqualTo(name.startsWith("barn") ? "BARN" : "PRODUCTION_BATCH");
        }
    }

    @Test
    void catalogGetReturnsOnlyWhitelistedFieldsAndExactSource() {
        UUID farm = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(catalog.barn(farm, id)).thenReturn(new BarnResponse(id, farm, "Barn", 30,
                BarnStatus.ACTIVE, "PRIVATE_DESCRIPTION", 4, Instant.EPOCH, Instant.EPOCH));
        assertThatCode(() -> tools.execute(farm, read("barn.get", id.toString()))).doesNotThrowAnyException();
        var result = tools.execute(farm, read("barn.get", id.toString()));
        assertThat(json.valueToTree(result.data()).toString())
                .contains("capacity", "occupancy").doesNotContain("PRIVATE_", "farmId", "createdAt");
        assertThat(result.sources()).containsExactly(new SourceRef("BARN", id));
    }

    @Test
    void rejectsForgedCatalogArgumentsBeforeQuery() {
        UUID farm = UUID.randomUUID();
        for (AgentIntent intent : List.of(read("barn.get", "1-1-1-1-1"),
                read("barn.list", UUID.randomUUID().toString()),
                new AgentIntent(ReplyKind.READ, "production_batch.list", null, null, "2026-01-01", null, null, null))) {
            assertThatThrownBy(() -> tools.execute(farm, intent)).isInstanceOf(AppException.class);
        }
    }

    private static AgentIntent read(String name, String id) {
        return new AgentIntent(ReplyKind.READ, name, id, null, null, null, null, null);
    }
}
