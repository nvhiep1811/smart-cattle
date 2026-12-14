package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** High 01: EntitlementPolicyCodec supports v4 fixed-period window policies while keeping v1-v3 strictly isolated. */
class EntitlementPolicyCodecV4Test {
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();

    @Test
    void roundTripsValidSchemaVersion4Policy() {
        var policy = new EntitlementPolicy(
                4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT,
                        Capability.LOT_PROFIT, Capability.SUPPORT_PRIORITY),
                PolicyLimits.windowLimits(200L, 1_000L, 5));

        String encoded = codec.encode(policy);
        assertThat(encoded).doesNotContain("activeCattle", "workerSeats", "farms", "aiAgentMonthly", "aiVisionMonthly");
        var decoded = codec.decode(encoded);
        assertThat(decoded).isEqualTo(policy);
    }

    @Test
    void rejectsSupportPriorityInV2AndWindowKeysInLegacyVersions() {
        String v2WithPriority = """
                {"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION","SUPPORT_PRIORITY"],
                 "limits":{"activeCattle":100,"workerSeats":4,"aiAgentMonthly":40,"aiVisionMonthly":100}}
                """;
        assertThatThrownBy(() -> codec.decode(v2WithPriority))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));

        String v3WithWindowKeys = """
                {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION"],
                 "limits":{"activeCattle":100,"workerSeats":4,"aiAgentMonthly":40,"aiVisionMonthly":100,"farms":1,"aiWindowHours":5}}
                """;
        assertThatThrownBy(() -> codec.decode(v3WithWindowKeys))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));

        String v4WithHerdKeys = """
                {"schemaVersion":4,"capabilities":["AI_AGENT","AI_VISION"],
                 "limits":{"activeCattle":1000,"aiAgentWindowLimit":10,"aiVisionWindowLimit":20,"aiWindowHours":5}}
                """;
        assertThatThrownBy(() -> codec.decode(v4WithHerdKeys))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void rejectsZeroWindowHoursOrQuotaWithoutCapabilityInV4() {
        String zeroHours = """
                {"schemaVersion":4,"capabilities":["AI_VISION"],
                 "limits":{"aiAgentWindowLimit":0,"aiVisionWindowLimit":20,"aiWindowHours":0}}
                """;
        assertThatThrownBy(() -> codec.decode(zeroHours))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));

        String quotaWithoutCap = """
                {"schemaVersion":4,"capabilities":[],
                 "limits":{"aiAgentWindowLimit":0,"aiVisionWindowLimit":20,"aiWindowHours":5}}
                """;
        assertThatThrownBy(() -> codec.decode(quotaWithoutCap))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void legacyV1V2V3StillDecodeAndEncodeUnchanged() {
        String v3 = """
                {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT"],
                 "limits":{"activeCattle":100,"workerSeats":4,"aiAgentMonthly":100,"aiVisionMonthly":150,"farms":3}}
                """;
        var decoded = codec.decode(v3);
        assertThat(decoded.schemaVersion()).isEqualTo(3);
        assertThat(decoded.limits().activeCattle()).isEqualTo(100L);
        assertThat(decoded.limits().aiWindowHours()).isNull();
        assertThat(codec.decode(codec.encode(decoded))).isEqualTo(decoded);
    }
}
