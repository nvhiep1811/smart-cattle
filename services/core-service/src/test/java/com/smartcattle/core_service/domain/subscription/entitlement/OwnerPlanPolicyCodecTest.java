package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OwnerPlanPolicyCodecTest {
    private static final String STANDARD = """
            {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT"],"limits":{"activeCattle":200,"workerSeats":7,"aiAgentMonthly":200,"aiVisionMonthly":300,"farms":3}}
            """;
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();

    @Test
    void readsAndWritesTheOwnerPolicy() {
        var policy = codec.decode(STANDARD);
        assertThat(policy.schemaVersion()).isEqualTo(3);
        assertThat(policy.capabilities()).extracting(Enum::name)
                .containsExactlyInAnyOrder("AI_AGENT", "AI_VISION", "FCR_REPORT", "LOT_PROFIT");
        assertThat(codec.encode(policy)).isEqualTo(STANDARD.strip());
    }

    @Test
    void acceptsAnExplicitUnlimitedFarmAllowance() {
        String unlimited = STANDARD.replace("\"farms\":3", "\"farms\":null");
        assertThat(codec.encode(codec.decode(unlimited))).isEqualTo(unlimited.strip());
    }

    @Test
    void rejectsMissingExtraAndNegativeLimitsInV3() {
        rejects(STANDARD.replace(",\"farms\":3", ""));
        rejects(STANDARD.replace("\"farms\":3", "\"farms\":3,\"extra\":0"));
        rejects(STANDARD.replace("\"farms\":3", "\"farms\":-1"));
    }

    @Test
    void legacyPoliciesRejectNewCapabilities() {
        String v2 = STANDARD.replace("\"schemaVersion\":3", "\"schemaVersion\":2").replace(",\"farms\":3", "");
        rejects(v2);
    }

    private void rejects(String policy) {
        assertThatThrownBy(() -> codec.decode(policy)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
