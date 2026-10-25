package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class AiInvocationContextTest {
    @Test void bindingsCannotBeMutatedOrMoveAcrossFarmAndTokenVersionDoesNotTruncate() {
        UUID farm = UUID.randomUUID(); var binding = new CredentialBinding(farm, Provider.OPENAI, UUID.randomUUID(), 1);
        var source = new HashMap<Provider, CredentialBinding>(); source.put(Provider.OPENAI, binding);
        var context = new AiInvocationContext(farm, UUID.randomUUID(), 2147483650L, FarmRole.FARM_OWNER, Mode.BYOK, 1, false, source);
        source.clear(); assertThat(context.credentialBindings()).containsEntry(Provider.OPENAI, binding);
        assertThat(context.userTokenVersion()).isEqualTo(2147483650L);
        assertThatThrownBy(() -> context.credentialBindings().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new AiInvocationContext(UUID.randomUUID(), context.actorId(), 0, FarmRole.FARM_OWNER,
                Mode.BYOK, 1, false, Map.of(Provider.OPENAI, binding))).isInstanceOf(IllegalArgumentException.class);
        assertThat(context.toString()).doesNotContain(farm.toString(), context.actorId().toString());
    }
    @Test void hybridWithoutConsentAndNegativeVersionAreRejected() {
        assertThatThrownBy(() -> new AiInvocationContext(UUID.randomUUID(), UUID.randomUUID(), 0, FarmRole.FARM_OWNER,
                Mode.HYBRID, 1, false, Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiInvocationContext(UUID.randomUUID(), UUID.randomUUID(), -1, FarmRole.FARM_OWNER,
                Mode.PLATFORM, 0, false, Map.of())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void platformSnapshotCannotCarryAnInactiveFarmKey() {
        UUID farm = UUID.randomUUID();
        assertThatThrownBy(() -> new AiInvocationContext(farm, UUID.randomUUID(), 0, FarmRole.FARM_OWNER,
                Mode.PLATFORM, 1, false, Map.of(Provider.OPENAI, new CredentialBinding(farm, Provider.OPENAI, UUID.randomUUID(), 1))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
