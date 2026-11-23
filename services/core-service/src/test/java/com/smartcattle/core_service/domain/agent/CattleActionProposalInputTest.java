package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;

import com.smartcattle.core_service.common.exception.AppException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CattleActionProposalInputTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ActionPayloadCodec input = new ActionPayloadCodec(json);
    private static final String CATTLE = "00000000-0000-0000-0000-000000000001";
    private static final String BARN = "00000000-0000-0000-0000-000000000002";

    @Test
    void growthKeepsExactWeightAndTargetWithoutAddingDerivedAdgOrClientBasis() {
        var command = input.parseStored("growth_record.create", json.readTree("""
                {"cattleId":"%s","measuredAt":"2026-02-01T08:30:00","weightKg":234.567,"note":"Recorded weight"}
                """.formatted(CATTLE)));
        var payload = json.valueToTree(command.payload());
        assertThat(payload.path("cattleId").asString()).isEqualTo(CATTLE);
        assertThat(payload.path("weightKg").decimalValue()).isEqualByComparingTo("234.567");
        assertThat(payload.has("executionBasis")).isFalse();
        assertThat(payload.has("adgKgPerDay")).isFalse();
        for (String extra : List.of("executionBasis", "farmId", "createdBy", "adgKgPerDay")) {
            var forged = payload.deepCopy();
            ((ObjectNode) forged).put(extra, "forged");
            assertThatThrownBy(() -> input.parseStored("growth_record.create", forged)).isInstanceOf(AppException.class);
        }
    }

    @Test
    void movementAcceptsOnlyExplicitTargetDestinationTimeAndReason() {
        var command = input.parseStored("cattle_movement.create", json.readTree("""
                {"cattleId":"%s","toBarnId":"%s","movedAt":"2026-02-01T09:30:00","reason":"Observed relocation"}
                """.formatted(CATTLE, BARN)));
        var payload = json.valueToTree(command.payload());
        assertThat(payload.path("cattleId").asString()).isEqualTo(CATTLE);
        assertThat(payload.path("toBarnId").asString()).isEqualTo(BARN);
        assertThat(payload.path("reason").asString()).isEqualTo("Observed relocation");
        assertThat(payload.has("fromBarnId")).isFalse();
    }

    @Test
    void numericStringsMissingTargetsAndForgedMovementBasisAreRejected() {
        for (String body : List.of(
                "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-02-01T08:30:00\",\"weightKg\":\"234.567\"}",
                "{\"measuredAt\":\"2026-02-01T08:30:00\",\"weightKg\":234.567}",
                "{\"cattleId\":\"1-1-1-1-1\",\"measuredAt\":\"2026-02-01T08:30:00\",\"weightKg\":234.567}")) {
            assertThatThrownBy(() -> input.parseStored("growth_record.create", json.readTree(body)))
                    .isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> input.parseStored("cattle_movement.create", json.readTree("""
                {"cattleId":"%s","toBarnId":"%s","movedAt":"2026-02-01T09:30:00","reason":"Recorded","fromBarnId":"%s"}
                """.formatted(CATTLE, BARN, BARN)))).isInstanceOf(AppException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"\"2026-02-01T08:30:00Z\"", "\"2026-02-01T08:30:00+07:00\"",
            "\"2026-02-01T08:30:00-03:00\"", "[2026,2,1,8,30]", "null", "1234"})
    void newCommandTimesNeverCoerceZonesArraysOrNontextValues(String timestamp) {
        assertThatThrownBy(() -> input.parseStored("growth_record.create", json.readTree(
                "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":" + timestamp + ",\"weightKg\":234.567}")))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> input.parseStored("cattle_movement.create", json.readTree(
                "{\"cattleId\":\"" + CATTLE + "\",\"toBarnId\":\"" + BARN + "\",\"movedAt\":" + timestamp + ",\"reason\":\"Phân đàn\"}")))
                .isInstanceOf(AppException.class);
    }
}
