package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolInputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Group B RED: existing operational reads must be discoverable without opening authority or private fields. */
class AdditionalReadToolsContractTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final BusinessToolCatalog catalog = new BusinessToolCatalog(json);
    private final BusinessToolInputPolicy inputs = new BusinessToolInputPolicy(json);
    private final BusinessToolOutputPolicy outputs = new BusinessToolOutputPolicy(json);

    @ParameterizedTest @ValueSource(strings = {"care.record.get", "vaccination.record.get"})
    void currentClinicalStateSurvivesPublicToolProjectionWithoutPrivateHistory(String name) {
        var data = json.createObjectNode().put("id", "fixture-id").put("recordStatus", "VOIDED")
                .put("recordVersion", 2).put("updatedAt", "2026-10-24T00:00:00Z")
                .put("reason", "PRIVATE_REASON").put("before", "PRIVATE_HISTORY").put("costAmount", 123);
        var projected = json.valueToTree(outputs.project(new BusinessReadOperations.Result(name, "Historical actual", data)).data());
        assertThat(projected.path("recordStatus").asString()).isEqualTo("VOIDED");
        assertThat(projected.path("recordVersion").asLong()).isEqualTo(2);
        assertThat(projected.path("updatedAt").asString()).isEqualTo("2026-10-24T00:00:00Z");
        assertThat(projected.toString()).doesNotContain("PRIVATE_", "costAmount");
    }

    @ParameterizedTest @ValueSource(strings = {"work.get", "care.schedule.get", "feeding.schedule.get", "vaccination.schedule.get",
            "care.record.get", "feeding.log.get", "vaccination.record.get"})
    void selectedDetailsHaveClosedCanonicalResourceInputs(String name) {
        UUID id = UUID.randomUUID();
        assertThatNoException().isThrownBy(() -> {
            var definition = catalog.read(name);
            assertThat(definition.ownerOnly()).isFalse();
            assertThat(definition.requiredScope()).isEqualTo("mcp.read");
            var intent = inputs.read(definition, json.valueToTree(Map.of("resourceId", id.toString())));
            assertThat(intent.toolName()).isEqualTo(name);
            assertThat(intent.resourceId()).isEqualTo(id);
            assertThatThrownBy(() -> inputs.read(definition, json.valueToTree(Map.of("resourceId", id.toString(), "farmId", id.toString()))))
                    .isInstanceOf(AppException.class);
        });
    }

    @ParameterizedTest @ValueSource(strings = {"care.record.list", "feeding.log.list", "vaccination.record.list"})
    void selectedRecordPagesKeepTheExistingBoundedEmptyInput(String name) {
        assertThatNoException().isThrownBy(() -> {
            var definition = catalog.read(name);
            assertThat(inputs.read(definition, json.createObjectNode()).toolName()).isEqualTo(name);
            assertThatThrownBy(() -> inputs.read(definition, json.valueToTree(Map.of("size", 100000))))
                    .isInstanceOf(AppException.class);
        });
    }

    @ParameterizedTest @ValueSource(strings = {"care.record.get", "feeding.log.get", "vaccination.record.get"})
    void operationalRecordProjectionNeverForwardsPrivateNotesCostsOrEvidence(String name) {
        var data = json.createObjectNode().put("id", "fixture-id").put("note", "PRIVATE_NOTE").put("unitPrice", 1000)
                .put("costAmount", 5000).put("reaction", "PRIVATE_REACTION").put("executionSessionId", "PRIVATE_PROOF")
                .put("createdBy", "PRIVATE_ACTOR");
        var projected = json.valueToTree(outputs.project(new BusinessReadOperations.Result(name, "Recorded observation", data)).data());
        assertThat(projected.path("id").asString()).isEqualTo("fixture-id");
        assertThat(projected.toString()).doesNotContain("PRIVATE_", "unitPrice", "costAmount", "executionSessionId", "createdBy", "reaction");
    }
}
