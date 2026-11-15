package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Reflection lets main compile/run RED against unchanged production classes, without behavior stubs. */
class AgentProposalToolRolesTest {
    private static final Set<String> MEMBER = Set.of("feeding_log.create", "care_record.create",
            "vaccination_record.create", "growth_record.create");
    private static final Set<String> OWNER = Set.of("care_schedule.create", "feeding_schedule.create",
            "vaccination_schedule.create", "work_task.create", "sale_plan.create", "cattle_movement.create",
            "feeding_log.create", "care_record.create", "vaccination_record.create", "growth_record.create");

    @Test
    void selfHistoryRetainsItsClosedTenToolBoundaryAndDoesNotExposeReadOrProposalAliases() throws Throwable {
        Set<String> owner = toolsFor(true), member = toolsFor(false);
        assertThat(owner).containsExactlyInAnyOrderElementsOf(OWNER);
        assertThat(member).containsExactlyInAnyOrderElementsOf(MEMBER);
        assertThatThrownBy(owner::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(member::clear).isInstanceOf(UnsupportedOperationException.class);
        // These are different authority surfaces, not aliases accepted by the SELF role boundary.
        for (String foreign : Set.of("cattle.get", "care_schedule.propose_create", "proposal.execute", "future_tool.create")) {
            assertThat(owner.contains(foreign)).as(foreign).isFalse();
            assertThat(member.contains(foreign)).as(foreign).isFalse();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "care_schedule.create,true", "feeding_schedule.create,true", "vaccination_schedule.create,true",
            "work_task.create,true", "sale_plan.create,true", "cattle_movement.create,true",
            "feeding_log.create,false", "care_record.create,false", "vaccination_record.create,false",
            "growth_record.create,false"
    })
    void selfRoleRequirementAndHistoryVisibilityUseTheSameClosedMatrix(String tool, boolean ownerOnly) throws Throwable {
        assertThat(invoke("ownerOnly", String.class, tool)).isEqualTo(ownerOnly);
        assertThat(toolsFor(true).contains(tool)).isTrue();
        assertThat(toolsFor(false).contains(tool)).isEqualTo(!ownerOnly);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"cattle.get", "care_schedule.propose_create", "proposal.execute", "future_tool.create"})
    void unknownCommandsFailClosedWithInvalidInput(String tool) {
        assertThatThrownBy(() -> invoke("ownerOnly", String.class, tool))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_INPUT);
    }

    @Test
    void catalogConsistencyDoesNotConflateSelfRolesWithDelegatedOwnerApproval() throws Throwable {
        BusinessToolCatalog catalog = new BusinessToolCatalog(JsonMapper.builder().build());
        Map<String, Boolean> delegatedExceptions = Map.of("growth_record.create", false, "cattle_movement.create", false);
        for (String command : OWNER) {
            String external = catalog.externalWrite(command);
            var definition = catalog.writeDefinitions().stream().filter(value -> value.name().equals(external))
                    .findFirst().orElseThrow();
            assertThat(invoke("ownerOnly", String.class, command)).as(command).isEqualTo(definition.ownerOnly());
            assertThat(catalog.supportsOwnerApproval(external)).as(command)
                    .isEqualTo(delegatedExceptions.getOrDefault(command, true));
        }
        // Catalog expansion must never automatically expand Agent's ten supported SELF commands.
        assertThat(toolsFor(true)).containsExactlyInAnyOrderElementsOf(OWNER);
    }

    @SuppressWarnings("unchecked")
    private Set<String> toolsFor(boolean owner) throws Throwable {
        return (Set<String>) invoke("toolsFor", boolean.class, owner);
    }

    private Object invoke(String method, Class<?> argumentType, Object argument) throws Throwable {
        try {
            Class<?> roles = Class.forName("com.smartcattle.core_service.domain.agent.dialogue.AgentProposalToolRoles");
            Method operation = roles.getDeclaredMethod(method, argumentType);
            operation.setAccessible(true);
            return operation.invoke(null, argument);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } catch (ReflectiveOperationException missingMetadata) {
            throw new AssertionError("Shared SELF role metadata is not available yet", missingMetadata);
        }
    }
}
