package com.smartcattle.core_service.domain.agent.dialogue;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;

class AgentTurnTelemetryTest {
    @Test void fallbackIsNotASuccessAndDoesNotLeaveTheKeyOnTheThread() throws Exception {
        var meters = new SimpleMeterRegistry();
        var request = new MockHttpServletRequest("POST", "/api/v1/agent/conversations/abc/messages");
        request.addHeader("Idempotency-Key", "abc");
        var response = new MockHttpServletResponse();
        new AgentTurnTelemetry(meters).doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("agentRef")).isEqualTo("ba7816bf8f01");
            AgentTurnTelemetry.phase("lookup");
            AgentTurnTelemetry.fallback();
            response.setStatus(201);
        });
        assertThat(MDC.get("agentRef")).isNull();
        assertThat(response.getHeader("X-Agent-Reference")).isEqualTo("ba7816bf8f01");
        assertThat(meters.get("smartcattle.agent.turn").tag("outcome", "fallback").timer().count()).isOne();
        assertThat(meters.get("smartcattle.agent.phase").tag("phase", "lookup").timer().count()).isOne();
    }
}
