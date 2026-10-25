package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

import com.smartcattle.core_service.domain.business_tool.execution.ActualRecordTools;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.business_tool.execution.CareScheduleProposalPolicy;
import com.smartcattle.core_service.domain.business_tool.execution.CattleActionTools;
import com.smartcattle.core_service.domain.business_tool.execution.SalePlanActionTool;
import com.smartcattle.core_service.domain.business_tool.execution.ScheduleActionTools;

import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.operations.care.CareService;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Tests the different proposal/executor privilege seams without replacing SecurityContext with an Owner. */
class DelegatedToolValidationTest {
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final ActionPayloadCodec input = new ActionPayloadCodec(json);
    private final TenantAccessPolicy access = mock(TenantAccessPolicy.class);
    private final CareScheduleProposalPolicy care = mock(CareScheduleProposalPolicy.class);
    private final ScheduleActionTools schedules = mock(ScheduleActionTools.class);
    private final SalePlanActionTool sales = mock(SalePlanActionTool.class);
    private final ActualRecordTools actuals = mock(ActualRecordTools.class);
    private final BusinessActionRegistry registry = new BusinessActionRegistry(input, access, care,
            mock(CareService.class), schedules, sales, actuals, mock(CattleActionTools.class));
    private final UUID farm = UUID.randomUUID(), user = UUID.randomUUID(), membership = UUID.randomUUID();
    private final RequesterSnapshot requester = new RequesterSnapshot(Origin.INTERNAL_AGENT, farm, user, membership,
            8, (long) Integer.MAX_VALUE + 2, UUID.randomUUID(), null, null);
    private FarmMembership member;

    @BeforeEach void currentWorker() {
        User actor = new User(); actor.setId(user); actor.setTokenVersion(requester.tokenVersion());
        member = new FarmMembership(); member.setId(membership); member.setUser(actor);
        member.setVersion(8); member.setFarmRole(FarmRole.FIELD_WORKER);
        when(access.require(farm, false)).thenReturn(member);
        when(access.require(farm, true)).thenThrow(new AppException(ErrorCode.FORBIDDEN));
        when(schedules.validateWork(eq(farm), any())).thenAnswer(call -> valid("work_task.create", call.getArgument(1)));
        when(schedules.validateFeeding(eq(farm), any())).thenAnswer(call -> valid("feeding_schedule.create", call.getArgument(1)));
        when(schedules.validateVaccination(eq(farm), any())).thenAnswer(call -> valid("vaccination_schedule.create", call.getArgument(1)));
        when(sales.validate(eq(farm), any())).thenAnswer(call -> valid("sale_plan.create", call.getArgument(1)));
        when(actuals.validateCare(eq(farm), any())).thenAnswer(call -> valid("care_record.create", call.getArgument(1)));
        when(actuals.validateFeeding(eq(farm), any())).thenAnswer(call -> valid("feeding_log.create", call.getArgument(1)));
        when(actuals.validateVaccination(eq(farm), any())).thenAnswer(call -> valid("vaccination_record.create", call.getArgument(1)));
    }
    static Stream<String> tools() { return Stream.of("care_schedule.create", "feeding_schedule.create", "vaccination_schedule.create",
            "work_task.create", "sale_plan.create", "care_record.create", "feeding_log.create", "vaccination_record.create"); }
    static Stream<String> planningTools() { return tools().limit(5); }

    @ParameterizedTest @MethodSource("tools") void workerCanValidateProposalWithoutGettingExecutorPrivilege(String tool) {
        var action = registry.validateForProposal(requester, tool, payload(tool));
        assertThat(action.command()).isEqualTo(input.parseStored(tool, payload(tool)));
        assertThat(member.getFarmRole()).isEqualTo(FarmRole.FIELD_WORKER);
    }
    @ParameterizedTest @MethodSource("planningTools") void legacyExecutorStillRequiresOwner(String tool) {
        assertThatThrownBy(() -> registry.validateStored(farm, user, tool, payload(tool))).isInstanceOf(AppException.class);
    }
    @Test void staleOrNonWorkerSnapshotCannotUseTheProposalEntryPoint() {
        member.setVersion(9);
        assertThatThrownBy(() -> registry.validateForProposal(requester, "care_record.create", payload("care_record.create"))).isInstanceOf(AppException.class);
        member.setVersion(8); member.setFarmRole(FarmRole.FARM_OWNER);
        assertThatThrownBy(() -> registry.validateForProposal(requester, "care_record.create", payload("care_record.create"))).isInstanceOf(AppException.class);
    }

    private JsonNode payload(String tool) {
        // Parser-only fixture: domain content validators are separately covered by integration tests.
        return json.readTree(tool.equals("care_schedule.create")
                ? "{\"barnId\":\"00000000-0000-0000-0000-000000000001\",\"taskContent\":\"Inspect\",\"scheduledAt\":\"2035-01-01T10:00:00\",\"priority\":\"NORMAL\",\"durationMinutes\":30}"
                : "{}");
    }
    private ValidatedAction valid(String tool, Object payload) {
        return new ValidatedAction(input.parseStored(tool, json.valueToTree(payload)), "FARM", farm, payload);
    }
}
