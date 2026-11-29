package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolInputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpToolRoundTripContractTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @ParameterizedTest
    @CsvSource({"feeding.schedule.list,from", "feeding.schedule.list,to",
            "care.schedule.list,from", "care.schedule.list,to"})
    void rejectsHalfSpecifiedDateWindowAsInvalidInput(String tool, String field) {
        var definition = new BusinessToolCatalog(json).read(tool);
        assertThatThrownBy(() -> new BusinessToolInputPolicy(json).read(definition,
                json.valueToTree(Map.of(field, "2026-11-28"))))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"feeding.schedule.get", "care.schedule.get", "vaccination.schedule.get"})
    void exposesAuthorizedDurationWithoutAddingPrivateFields(String tool) {
        var result = new BusinessToolOutputPolicy(json).project(new Result(tool, "Schedule retrieved.",
                Map.of("durationMinutes", 30, "privateNote", "excluded"), List.of()));
        var projected = json.valueToTree(result.data());
        assertThat(projected.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(projected.has("privateNote")).isFalse();
    }

    @Test
    void preservesVaccinationScheduleTimeInReadProjection() {
        var result = new BusinessToolOutputPolicy(json).project(new Result("vaccination.schedule.get",
                "Schedule retrieved.", Map.of("scheduledTime", "09:00:00"), List.of()));
        assertThat(json.valueToTree(result.data()).path("scheduledTime").asString()).isEqualTo("09:00:00");
    }

    @ParameterizedTest
    @CsvSource({"PENDING,NOT_EXECUTED,false,PENDING", "CONFIRMED_PENDING_EXECUTION,NOT_EXECUTED,false,AWAITING_EXECUTION",
            "CONFIRMED_PENDING_EXECUTION,SUCCEEDED,true,EXECUTED", "REJECTED,NOT_EXECUTED,false,REJECTED",
            "CONFIRMED_PENDING_EXECUTION,EXPIRED,false,EXPIRED"})
    void reportsLifecycleWithoutRewritingLegacyFields(String status, String execution, boolean executed, String expected) {
        var response = new Response(null, "care_schedule.create", status, execution,
                null, null, executed, null, null);
        var serialized = json.valueToTree(response);
        assertThat(serialized.path("status").asString()).isEqualTo(status);
        assertThat(serialized.path("executionStatus").asString()).isEqualTo(execution);
        assertThat(serialized.path("lifecycleStatus").asString()).isEqualTo(expected);
    }
}
