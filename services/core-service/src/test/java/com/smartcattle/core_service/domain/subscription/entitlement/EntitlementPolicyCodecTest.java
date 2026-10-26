package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EntitlementPolicyCodecTest {
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();
    private static final String UNLIMITED = """
            {"schemaVersion":1,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null}}
            """;

    @Test
    void explicitUnlimitedIsValid() {
        var policy = codec.decode(UNLIMITED);
        assertThat(policy.limits().activeCattle()).isNull();
        assertThat(policy.limits().workerSeats()).isNull();
        assertThat(policy.capabilities()).isEmpty();
        assertThat(policy.schemaVersion()).isEqualTo(1);
    }

    @Test
    void missingLimitIsNotUnlimited() {
        invalid("{\"schemaVersion\":1,\"capabilities\":[],\"limits\":{\"activeCattle\":null}}");
    }

    @Test
    void zeroAndMaximumLongAreValidWithoutInventingCommercialDefaults() {
        var policy = codec.decode("""
                {"schemaVersion":1,"capabilities":["AI_VISION","AI_AGENT"],
                 "limits":{"activeCattle":0,"workerSeats":9223372036854775807}}
                """);
        assertThat(policy.limits()).isEqualTo(new PolicyLimits(0L, Long.MAX_VALUE));
        assertThat(policy.capabilities()).containsExactlyInAnyOrder(Capability.AI_AGENT, Capability.AI_VISION);
        assertThat(codec.decode(codec.encode(policy))).isEqualTo(policy);
        assertThat(codec.encode(policy)).contains("[\"AI_AGENT\",\"AI_VISION\"]");
    }

    @ParameterizedTest
    @MethodSource("invalidJson")
    void rejectsUnsupportedOrAmbiguousJson(String json) {
        invalid(json);
    }

    private static Stream<String> invalidJson() {
        return Stream.of(null, "", "{", "null", "[]", UNLIMITED + " {}",
                UNLIMITED.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                UNLIMITED.replace("\"schemaVersion\":1", "\"schemaVersion\":1.0"),
                UNLIMITED.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
                UNLIMITED.replace("\"schemaVersion\":1,", ""),
                UNLIMITED.replace("\"capabilities\":[]", "\"capabilities\":null"),
                UNLIMITED.replace("\"capabilities\":[]", "\"capabilities\":[\"UNKNOWN\"]"),
                UNLIMITED.replace("\"capabilities\":[]", "\"capabilities\":[\"AI_AGENT\",\"AI_AGENT\"]"),
                UNLIMITED.replace("\"capabilities\":[]", "\"capabilities\":[null]"),
                UNLIMITED.replace("\"capabilities\":[]", "\"capabilities\":[true]"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":-1"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":1.5"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":1.0"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":9223372036854775808"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":\"5\""),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":true"),
                UNLIMITED.replace("\"activeCattle\":null", "\"activeCattle\":null,\"activeCattle\":10"),
                UNLIMITED.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"extra\":0"),
                UNLIMITED.replace("\"workerSeats\":null", "\"workerSeats\":null,\"other\":0"),
                " ".repeat(8192) + UNLIMITED);
    }

    @Test
    void rejectsInvalidTypedPoliciesBeforeEncoding() {
        for (var policy : new EntitlementPolicy[] {null,
                new EntitlementPolicy(2, Set.of(), new PolicyLimits(null, null)),
                new EntitlementPolicy(1, null, new PolicyLimits(null, null)),
                new EntitlementPolicy(1, Set.of(), null),
                new EntitlementPolicy(1, Set.of(), new PolicyLimits(-1L, 0L))}) {
            assertThatThrownBy(() -> codec.encode(policy)).isInstanceOfSatisfying(AppException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    private void invalid(String json) {
        assertThatThrownBy(() -> codec.decode(json)).isInstanceOfSatisfying(AppException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
