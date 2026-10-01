package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiRequestKeyTest {
    @Test void canonicalizesIdentityWithoutCreatingAnotherRetryPool() {
        var key = AiRequestKey.parse("2026-10:ABCDEFAB-1234-4567-89AB-ABCDEFABCDEF");
        assertThat(key.value()).isEqualTo("2026-10:abcdefab-1234-4567-89ab-abcdefabcdef");
        assertThat(key.month().toString()).isEqualTo("2026-10");
        assertThat(key.id()).isEqualTo(UUID.fromString("abcdefab-1234-4567-89ab-abcdefabcdef"));
    }

    @ParameterizedTest @NullAndEmptySource
    @ValueSource(strings = {"2026-1:abcdefab-1234-4567-89ab-abcdefabcdef",
            "2026-13:abcdefab-1234-4567-89ab-abcdefabcdef", "0000-10:abcdefab-1234-4567-89ab-abcdefabcdef",
            "2026-10:1-1-1-1-1", " 2026-10:abcdefab-1234-4567-89ab-abcdefabcdef",
            "2026-10:abcdefab-1234-4567-89ab-abcdefabcdef\n", "2026-10:not-a-uuid"})
    void rejectsMalformedKeysRatherThanMintingAnIdentity(String value) {
        assertThatThrownBy(() -> AiRequestKey.parse(value)).isInstanceOf(AppException.class);
    }

    @Test void fingerprintsSeparateKindTargetAndLengthDelimitedContent() {
        UUID target = UUID.fromString("11111111-1111-4111-8111-111111111111");
        var message = AiRequestFingerprint.agent(AiUsageDtos.AiOperationKind.AGENT_MESSAGE, target, "ghi nhận");
        assertThat(message).matches("[a-f0-9]{64}");
        assertThat(AiRequestFingerprint.agent(AiUsageDtos.AiOperationKind.AGENT_MESSAGE, target, "ghi nhận"))
                .isEqualTo(message);
        assertThat(AiRequestFingerprint.agent(AiUsageDtos.AiOperationKind.AGENT_DRAFT, target, "ghi nhận"))
                .isNotEqualTo(message);
        assertThat(AiRequestFingerprint.agent(AiUsageDtos.AiOperationKind.AGENT_MESSAGE, UUID.randomUUID(), "ghi nhận"))
                .isNotEqualTo(message);
        String hash = "a".repeat(64);
        assertThat(AiRequestFingerprint.vision(target, hash, "image/jpeg", "ab:c"))
                .isNotEqualTo(AiRequestFingerprint.vision(target, hash, "image/jpeg", "a:bc"));
        assertThat(AiRequestFingerprint.vision(target, hash, "image/jpeg", null))
                .isEqualTo(AiRequestFingerprint.vision(target, hash, "image/jpeg", ""));
    }
}
