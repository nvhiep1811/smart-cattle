package com.smartcattle.core_service.integration.agent;

import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;

/** New deliberate work; retry tests must explicitly reuse their own key. */
final class AgentRetryTestFixtures {
    private AgentRetryTestFixtures() {}
    static String key() { return YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID(); }
}
