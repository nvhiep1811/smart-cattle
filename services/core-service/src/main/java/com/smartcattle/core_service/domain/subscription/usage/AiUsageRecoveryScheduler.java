package com.smartcattle.core_service.domain.subscription.usage;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.ai.usage.recovery-enabled", havingValue = "true", matchIfMissing = true)
public class AiUsageRecoveryScheduler {
    private final AiUsageRecoveryService recovery;
    private final AiUsageProperties properties;
    private final Clock aiUsageClock;

    @Scheduled(fixedDelayString = "${app.ai.usage.poll-delay:PT1M}", initialDelayString = "${app.ai.usage.poll-delay:PT1M}")
    public void scan() {
        try { recovery.reconcile(aiUsageClock.instant(), properties.batchSize()); }
        catch (RuntimeException failure) { log.warn("Scheduled AI usage reconciliation could not finish"); }
        // Retention is independently bounded and must not stop when one recovery pass fails.
        try { recovery.purgeTombstones(aiUsageClock.instant(), properties.batchSize()); }
        catch (RuntimeException failure) { log.warn("Scheduled AI usage retention could not finish"); }
    }
}
