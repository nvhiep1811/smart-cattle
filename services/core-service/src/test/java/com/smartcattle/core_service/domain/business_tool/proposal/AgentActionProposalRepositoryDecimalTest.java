package com.smartcattle.core_service.domain.business_tool.proposal;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;

import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The real typed-payload guard must accept exact valid prices, not only integer/scientific canonical inputs. */
class AgentActionProposalRepositoryDecimalTest {
    @ParameterizedTest @ValueSource(strings = {"60000.0", "60000.00", "60000.01", "999999999999999.99"})
    void validSelfSalePriceSurvivesTheStoredPayloadGuardWithoutLosingDecimalPrecision(String price) {
        var json = JsonMapper.builder().findAndAddModules().build(); var jdbc = mock(JdbcTemplate.class);
        var repository = new ProposalRepository(jdbc, json, new ActionPayloadCodec(json));
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID(), cattle = UUID.randomUUID();
        var command = new BusinessActionCommand.SalePlan(new SalePlanDtos.CreateRequest("Decimal fixture", LocalDate.of(2035, 1, 1), null, null,
                List.of(new SalePlanDtos.ItemRequest(cattle, new BigDecimal("200"), new BigDecimal(price), SalePlanDtos.PreparationStatus.PLANNED, null))));
        var row = new ProposalSnapshot(UUID.randomUUID(), conversation, farm, actor, "sale_plan.create", "FARM", farm, command,
                "PENDING", "NOT_EXECUTED", Instant.now().plusSeconds(3600), false, null, null, null);
        // Only the external JDBC storage is replaced; JSON serialization/parser/round-trip validation are real.
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ProposalSnapshot>>any(), any(Object[].class))).thenReturn(List.of(row));
        assertThatCode(() -> repository.createTyped(farm, actor, conversation, "sale_plan.create", "FARM", farm, command)).doesNotThrowAnyException();
    }
}
