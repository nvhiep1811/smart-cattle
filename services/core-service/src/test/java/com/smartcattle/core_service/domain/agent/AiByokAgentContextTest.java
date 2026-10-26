package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.api.AgentDtos;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

class AiByokAgentContextTest {
    @Test void legacyPortsCannotSilentlyDowngradeByokButPlatformRemainsCompatible() {
        var calls = new AtomicInteger();
        AgentIntentPlanner legacy = message -> { calls.incrementAndGet(); return new AgentIntent(AgentDtos.ReplyKind.READ, "cattle.list", null, null, null, null, null, null); };
        var byok = new AiInvocationContext(UUID.randomUUID(), UUID.randomUUID(), 0, FarmRole.FARM_OWNER, Mode.BYOK, 1, false, Map.of());
        assertThatThrownBy(() -> legacy.plan(byok, "Danh sách", List.of())).isInstanceOf(RuntimeException.class);
        assertThat(calls).hasValue(0);
        var platform = new AiInvocationContext(byok.farmId(), byok.actorId(), 0, FarmRole.FARM_OWNER, Mode.PLATFORM, 0, false, Map.of());
        assertThat(legacy.plan(platform, "Danh sách", List.of()).kind()).isEqualTo(AgentDtos.ReplyKind.READ);
        assertThat(calls).hasValue(1);
    }
}
