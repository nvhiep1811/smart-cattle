package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.dialogue.AgentReadTools;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgentAdvicePreparationTest {
    private final UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), cattle = UUID.randomUUID();
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @Test
    void emptyPageRemainsNoDataRatherThanBecomingAnInvalidRow() {
        context(new BusinessReadOperations.Result("barn.list", "retrieved", PageResponse.of(List.of(), 0, 10, 0)))
                .run(ctx -> {
                    var prepared = ctx.getBean(AgentAdviceService.class).prepare(farm, actor, intent("barn.list", null));
                    assertThat(prepared.contextStatus()).isEqualTo(ContextStatus.NO_DATA);
                    assertThat(prepared.facts()).isEmpty();
                    assertThat(prepared.sources()).isEmpty();
                });
    }

    @Test
    void historyPageRetainsRecordedWeightAndTruncationWithoutPrivateFields() {
        var page = PageResponse.of(List.of(Map.of("type", "INTAKE", "occurredAt", "2026-01-01T00:00:00",
                "details", Map.of("initialWeightKg", 200, "purchasePrice", 9876543, "note", "PRIVATE_NOTE"))), 0, 10, 12);
        context(new BusinessReadOperations.Result("cattle.history", "retrieved", page)).run(ctx -> {
            var prepared = ctx.getBean(AgentAdviceService.class).prepare(farm, actor, intent("cattle.history", cattle));
            assertThat(prepared.facts()).anyMatch(f -> f.field().equals("initialWeightKg") && f.value().equals(200));
            assertThat(prepared.sources()).containsExactly(new SourceRef("CATTLE", cattle));
            assertThat(prepared.truncated()).isTrue();
            assertThat(json.writeValueAsString(prepared)).doesNotContain("PRIVATE_NOTE", "purchasePrice", "9876543");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle.get", "cattle.list"})
    void typedCattleProducesSafeFactsAndChecksItsFarm(String tool) {
        CattleResponse cow = cow(farm);
        Object data = tool.endsWith(".list") ? PageResponse.of(List.of(cow), 0, 10, 1) : cow;
        context(new BusinessReadOperations.Result(tool, "retrieved", data)).run(ctx -> {
            var prepared = ctx.getBean(AgentAdviceService.class).prepare(farm, actor, intent(tool, cattle));
            assertThat(prepared.facts()).anyMatch(f -> f.field().equals("initialWeightKg")
                    && BigDecimal.valueOf(200).equals(f.value()));
            assertThat(prepared.sources()).containsExactly(new SourceRef("CATTLE", cattle));
            assertThat(json.writeValueAsString(prepared)).doesNotContain("PRIVATE_", "purchasePrice", "9876543");
        });
    }

    @Test
    void foreignFarmTypedCattleIsRejectedBeforeGeneration() {
        context(new BusinessReadOperations.Result("cattle.get", "retrieved", cow(UUID.randomUUID()))).run(ctx ->
                assertThatThrownBy(() -> ctx.getBean(AgentAdviceService.class)
                        .prepare(farm, actor, intent("cattle.get", cattle))).isInstanceOf(IllegalArgumentException.class));
    }

    private ApplicationContextRunner context(BusinessReadOperations.Result result) {
        return new ApplicationContextRunner()
                .withUserConfiguration(AgentAdviceService.class, AgentReadTools.class,
                        AgentAdviceGrounding.class, AgentAdviceRenderer.class)
                .withBean(BusinessReadOperations.class, () -> (requestedFarm, query) -> {
                    assertThat(requestedFarm).isEqualTo(farm);
                    assertThat(query.toolName()).isEqualTo(result.toolName());
                    return result;
                })
                .withBean(BusinessReadProjection.class, () -> new BusinessToolOutputPolicy(json))
                .withBean(AgentAdviceSourcePolicy.class, () -> mock(AgentAdviceSourcePolicy.class))
                .withBean(AgentAdviceGenerator.class, () -> request -> {
                    throw new AssertionError("Preparing advice must not dispatch a provider call");
                });
    }

    private AgentIntent intent(String tool, UUID resource) {
        return new AgentIntent(ReplyKind.ADVICE, tool, tool.equals("cattle.list") || resource == null ? null : resource.toString(),
                tool.equals("cattle.list") ? "cow" : null, null, null, null, null);
    }

    private CattleResponse cow(UUID farmId) {
        return new CattleResponse(cattle, farmId, "PRIVATE_CODE", "PRIVATE_BREED", Sex.FEMALE,
                LocalDate.of(2020, 1, 1), 72, Status.ACTIVE, null, null, "PRIVATE_NOTE", "PRIVATE_SOURCE",
                LocalDate.of(2025, 1, 1), BigDecimal.valueOf(9876543), BigDecimal.valueOf(200),
                "PRIVATE_HEALTH", Instant.EPOCH, Instant.EPOCH, null);
    }
}
