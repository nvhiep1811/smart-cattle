package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand.SalePlan;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolInputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class BusinessToolCatalogTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final BusinessToolCatalog catalog = new BusinessToolCatalog(json);
    private final BusinessToolInputPolicy inputs = new BusinessToolInputPolicy(json);

    @Test void readAllowlistIsExplicitAndDoesNotExposeFinancialOrGenericTools() {
        assertThat(catalog.readDefinitions().stream().map(definition -> definition.name())).containsExactlyInAnyOrder(
                "cattle.get", "cattle.list", "cattle.growth", "barn.list", "barn.get", "production_batch.list",
                "production_batch.get", "feeding.schedule.list", "care.schedule.list", "vaccination.schedule.list",
                "work.list", "herd.report", "feeding.report", "health.report", "work.get", "care.schedule.get",
                "feeding.schedule.get", "vaccination.schedule.get", "care.record.get", "care.record.list",
                "feeding.log.get", "feeding.log.list", "vaccination.record.get", "vaccination.record.list",
                "cattle.history", "growth.report", "fcr.summary", "fattening.summary", "work.availability",
                "stock.list", "stock.get", "stock.ledger", "feed.type.list", "work.assignee.list");
        assertThatThrownBy(() -> catalog.read("finance.summary")).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> catalog.read("diagnosis.history")).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> catalog.read("execute")).isInstanceOf(AppException.class);
    }
    @Test void eightWriteMappingsAreProposalOnlyWithStrictEnvelopeAndCanonicalPayloadSchemas() {
        // The original eight remain available; two additional cattle commands are SELF-only.
        assertThat(catalog.writeDefinitions()).hasSize(10);
        assertThat(catalog.internalWrite("work_task.propose_create")).isEqualTo("work_task.create");
        for (var definition : catalog.writeDefinitions()) {
            assertThat(definition.name()).endsWith(".propose_create");
            var schema = json.readTree(definition.inputSchema());
            assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
            assertThat(schema.path("properties").has("arguments")).isTrue();
            assertThat(schema.path("properties").has("idempotencyKey")).isTrue();
            assertThat(schema.toString()).doesNotContain("apiKey", "userId", "farmId");
            var modes = schema.at("/properties/approvalMode/enum");
            assertThat(modes).isEqualTo(json.readTree(List.of("growth_record.propose_create", "cattle_movement.propose_create")
                    .contains(definition.name()) ? "[\"SELF\"]" : "[\"SELF\",\"OWNER\"]"));
            assertThat(catalog.externalWrite(catalog.internalWrite(definition.name()))).isEqualTo(definition.name());
        }
        assertThatThrownBy(() -> catalog.internalWrite("proposal.execute")).isInstanceOf(AppException.class);
    }
    @Test void inputsRejectSpoofedAuthorityUnknownFieldsAndNoncanonicalResourceIds() {
        var empty = catalog.read("barn.list");
        assertThat(inputs.read(empty, json.readTree("{}" )).toolName()).isEqualTo("barn.list");
        for (String body : List.of("{\"farmId\":\"spoof\"}", "{\"userId\":\"spoof\"}", "{\"credentials\":\"secret\"}")) {
            assertThatThrownBy(() -> inputs.read(empty, json.readTree(body))).isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> inputs.read(catalog.read("cattle.get"), json.readTree("{\"resourceId\":\"1-1-1-1-1\"}")))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> inputs.read(catalog.read("feeding.report"), json.readTree("{\"from\":\"2026-02-30\",\"to\":\"2026-03-01\"}")))
                .isInstanceOf(AppException.class);
    }
    @Test void proposalSchemasMatchNarrowAgentConstraintsIncludingNestedOptionalFields() {
        for (var definition : catalog.writeDefinitions()) {
            var arguments = json.readTree(definition.inputSchema()).at("/properties/arguments");
            assertThat(arguments.has("$schema"))
                    .as("%s must not declare a dialect inside the arguments subschema", definition.name())
                    .isFalse();
            var properties = arguments.path("properties");
            if (List.of("feeding_schedule.propose_create", "care_schedule.propose_create", "vaccination_schedule.propose_create")
                    .contains(definition.name())) {
                assertThat(properties.at("/durationMinutes/minimum").asInt()).isEqualTo(1);
                assertThat(properties.at("/durationMinutes/maximum").asInt()).isEqualTo(1440);
            }
            if (definition.name().equals("vaccination_schedule.propose_create")) {
                assertThat(properties.at("/targetScope/const").asString()).isEqualTo("CATTLE");
                assertThat(properties.at("/cattleIds/minItems").asInt()).isEqualTo(1);
                assertThat(properties.at("/cattleIds/maxItems").asInt()).isEqualTo(20);
                assertThat(properties.at("/cattleIds/uniqueItems").asBoolean()).isTrue();
                assertThat(properties.at("/barnId/type").asString()).isEqualTo("null");
                assertThat(properties.at("/status/type").asString()).isEqualTo("null");
                assertThat(arguments.path("required").toString()).contains("cattleIds");
            }
            if (definition.name().equals("sale_plan.propose_create")) {
                assertThat(properties.at("/items/items/required")).isEqualTo(json.readTree("[\"cattleId\",\"preparationStatus\"]"));
                assertThat(properties.at("/items/items/additionalProperties").asBoolean()).isFalse();
            }
        }
    }
    @Test void salePlanProposalAdvertisesOnlyItsAcceptedArguments() {
        var sale = catalog.writeDefinitions().stream()
                .filter(definition -> definition.name().equals("sale_plan.propose_create")).findFirst().orElseThrow();
        var schema = json.readTree(sale.inputSchema()).at("/properties/arguments/properties");

        assertThat(schema.propertyNames())
                .containsExactlyInAnyOrder("name", "expectedSaleDate", "selectionCriteria", "note", "items");
        assertThat(schema.at("/items/items/properties").propertyNames())
                .containsExactlyInAnyOrder("cattleId", "expectedWeightKg", "expectedPricePerKg", "preparationStatus", "note");
    }

    @Test void salePlanProposalAcceptsEstimatesButRejectsRestOnlyFieldsInBothApprovalModes() {
        var sale = catalog.writeDefinitions().stream()
                .filter(definition -> definition.name().equals("sale_plan.propose_create")).findFirst().orElseThrow();
        var input = new BusinessToolProposalInput(new ActionPayloadCodec(json), json);
        var payload = Map.<String, Object>of("name", "Fixture sale plan", "expectedSaleDate", "2026-12-01",
                "items", List.of(Map.of("cattleId", "00000000-0000-4000-8000-000000000002",
                        "preparationStatus", "PLANNED", "expectedPricePerKg", 50000)));
        var restFields = Map.<String, Object>of("buyer", "Fixture buyer", "pricePerKg", 45000,
                "pickupAt", "2026-12-01T08:00:00");

        for (String mode : List.of("SELF", "OWNER")) {
            var envelope = json.createObjectNode().put("idempotencyKey", "00000000-0000-4000-8000-000000000001")
                    .put("approvalMode", mode);
            envelope.set("arguments", json.valueToTree(payload));
            var accepted = input.parse(sale, "sale_plan.create", envelope);
            assertThat(accepted.approvalMode().name()).isEqualTo(mode);
            assertThat(accepted.command()).isInstanceOfSatisfying(SalePlan.class, command ->
                    assertThat(command.payload().items().getFirst().expectedPricePerKg()).isEqualByComparingTo("50000"));

            for (var field : restFields.entrySet()) {
                var arguments = new LinkedHashMap<>(payload);
                arguments.put(field.getKey(), field.getValue());
                envelope.set("arguments", json.valueToTree(arguments));
                assertThatThrownBy(() -> input.parse(sale, "sale_plan.create", envelope))
                        .as("%s must reject the REST-only field %s", mode, field.getKey())
                        .isInstanceOfSatisfying(AppException.class,
                                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
            }
        }
    }

    @Test void cattleProjectionDoesNotOpenFinancialOrFreeTextFieldsThroughAReadTool() {
        var output = new BusinessToolOutputPolicy(json);
        var result = output.project(new BusinessReadOperations.Result("cattle.get", "retrieved", Map.of(
                "id", "fixture", "code", "C001", "purchasePrice", 9000000, "note", "private", "source", "private supplier")));
        var data = json.valueToTree(result.data());
        assertThat(data.path("code").asString()).isEqualTo("C001");
        assertThat(data.toString()).doesNotContain("purchasePrice", "private", "supplier");
    }

    @Test void animalReadSchemasAndInputPolicySupportExclusiveCattleCodeOrResourceId() {
        String id = "00000000-0000-0000-0000-000000000001";
        for (String required : List.of("cattle.get", "cattle.growth", "cattle.history")) {
            var def = catalog.read(required);
            var schema = json.readTree(def.inputSchema());
            assertThat(schema.at("/properties/cattleCode/type").asString()).isEqualTo("string");
            assertThat(schema.path("oneOf").size()).isEqualTo(2);
            assertThat(inputs.read(def, json.readTree("{\"cattleCode\":\"SC-001\"}")).cattleCode()).isEqualTo("SC-001");
            assertThat(inputs.read(def, json.readTree("{\"resourceId\":\"" + id + "\"}")).resourceId().toString()).isEqualTo(id);
            assertThatThrownBy(() -> inputs.read(def, json.readTree("{\"resourceId\":\"" + id + "\",\"cattleCode\":\"SC-001\"}")))
                    .isInstanceOf(AppException.class);
            assertThatThrownBy(() -> inputs.read(def, json.readTree("{}"))).isInstanceOf(AppException.class);
        }
        var vac = catalog.read("vaccination.record.list");
        assertThat(json.readTree(vac.inputSchema()).at("/properties/cattleCode/type").asString()).isEqualTo("string");
        assertThat(inputs.read(vac, json.readTree("{\"cattleCode\":\"SC-001\"}")).cattleCode()).isEqualTo("SC-001");
        assertThat(inputs.read(vac, json.readTree("{}")).cattleCode()).isNull();
        assertThatThrownBy(() -> inputs.read(vac, json.readTree("{\"resourceId\":\"" + id + "\",\"cattleCode\":\"SC-001\"}")))
                .isInstanceOf(AppException.class);

        var growthReport = catalog.read("growth.report");
        assertThat(json.readTree(growthReport.inputSchema()).at("/properties/cattleCode/type").asString()).isEqualTo("string");
        assertThat(inputs.read(growthReport, json.readTree("{\"cattleCode\":\"SC-001\",\"from\":\"2026-09-01\",\"to\":\"2026-10-01\"}"))
                .cattleCode()).isEqualTo("SC-001");
        assertThatThrownBy(() -> inputs.read(growthReport, json.readTree("{\"resourceId\":\"" + id + "\",\"cattleCode\":\"SC-001\"}")))
                .isInstanceOf(AppException.class);

        for (String nonAnimal : List.of("barn.get", "care.record.list")) {
            var def = catalog.read(nonAnimal);
            assertThatThrownBy(() -> inputs.read(def, json.readTree("{\"cattleCode\":\"SC-001\"}")))
                    .isInstanceOf(AppException.class);
        }
    }
}
