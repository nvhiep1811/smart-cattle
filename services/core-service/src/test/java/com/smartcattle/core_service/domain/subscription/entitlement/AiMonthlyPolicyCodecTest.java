package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiMonthlyPolicyCodecTest {
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();
    private final JsonMapper json = JsonMapper.builder().build();
    private static final String V2 = """
            {"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION"],
             "limits":{"activeCattle":null,"workerSeats":0,"aiAgentMonthly":31,"aiVisionMonthly":7}}
            """;

    @Test void schemaTwoRoundTripsExplicitMonthlyLimits() {
        assertThatCode(() -> codec.decode(V2)).doesNotThrowAnyException();
        var policy = codec.decode(V2);
        assertThat(policy.schemaVersion()).isEqualTo(2);
        var encoded = json.readTree(codec.encode(policy));
        assertThat(encoded.path("limits").path("aiAgentMonthly").longValue()).isEqualTo(31);
        assertThat(encoded.path("limits").path("aiVisionMonthly").longValue()).isEqualTo(7);
        assertThat(encoded.path("limits").path("activeCattle").isNull()).isTrue();
        assertThat(codec.decode(codec.encode(policy))).isEqualTo(policy);
    }

    @Test void schemaOneDoesNotGainMonthlyDefaults() {
        var policy = codec.decode("""
                {"schemaVersion":1,"capabilities":["AI_AGENT"],
                 "limits":{"activeCattle":100,"workerSeats":null}}
                """);
        var limits = json.readTree(codec.encode(policy)).path("limits");
        assertThat(limits.size()).isEqualTo(2);
        assertThat(limits.has("aiAgentMonthly")).isFalse();
        assertThat(limits.has("aiVisionMonthly")).isFalse();
    }

    @Test void zeroAndMaximumFiniteMonthlyLimitsAreValid() {
        String body = V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":0")
                .replace("\"aiVisionMonthly\":7", "\"aiVisionMonthly\":9223372036854775807");
        assertThatCode(() -> codec.decode(body)).doesNotThrowAnyException();
        var policy = codec.decode(body);
        var limits = json.readTree(codec.encode(policy)).path("limits");
        assertThat(limits.path("aiAgentMonthly").longValue()).isZero();
        assertThat(limits.path("aiVisionMonthly").longValue()).isEqualTo(Long.MAX_VALUE);
    }

    @Test void schemaOneApiSerializationKeepsOriginalKeysAndExplicitUnlimited() {
        var policy = codec.decode("""
                {"schemaVersion":1,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null}}
                """);
        var limits = json.readTree(json.writeValueAsString(policy)).path("limits");
        assertThat(limits.size()).isEqualTo(2);
        assertThat(limits.path("activeCattle").isNull()).isTrue();
        assertThat(limits.path("workerSeats").isNull()).isTrue();
        assertThat(limits.has("aiAgentMonthly")).isFalse();
        assertThat(limits.has("aiVisionMonthly")).isFalse();
    }

    @Test void schemaTwoRequiresBothMonthlyKeys() {
        invalid(V2.replace(",\"aiAgentMonthly\":31", ""));
        invalid(V2.replace(",\"aiVisionMonthly\":7", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "-1", "1.0", "1.5", "9223372036854775808", "\"31\"", "true"})
    void monthlyNullFractionNegativeAndOverflowRejected(String value) {
        invalid(V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":" + value));
        invalid(V2.replace("\"aiVisionMonthly\":7", "\"aiVisionMonthly\":" + value));
    }

    @Test void disabledCapabilityRequiresZeroMonthlyLimit() {
        invalid(V2.replace("[\"AI_AGENT\",\"AI_VISION\"]", "[\"AI_AGENT\"]"));
        String body = V2.replace("[\"AI_AGENT\",\"AI_VISION\"]", "[\"AI_AGENT\"]")
                .replace("\"aiVisionMonthly\":7", "\"aiVisionMonthly\":0");
        assertThatCode(() -> codec.decode(body)).doesNotThrowAnyException();
        assertThat(codec.decode(body).capabilities()).containsExactly(Capability.AI_AGENT);
    }

    @Test void duplicateAndUnknownKeysAreRejected() {
        invalid(V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":31,\"aiAgentMonthly\":999"));
        invalid(V2.replace("\"aiVisionMonthly\":7", "\"aiVisionMonthly\":7,\"other\":0"));
        invalid(V2.replace("\"schemaVersion\":2", "\"schemaVersion\":3"));
    }

    private void invalid(String body) {
        assertThatThrownBy(() -> codec.decode(body)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
