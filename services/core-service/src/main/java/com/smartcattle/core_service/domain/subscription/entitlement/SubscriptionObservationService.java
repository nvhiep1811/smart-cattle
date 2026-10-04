package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionObservationDto.AiUsageCounter;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionObservationDto.Scope;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionObservationDto.SubscriptionCounter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** Bounded read-only projection, never a general metrics browser or an ENFORCE readiness verdict. */
@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SubscriptionObservationService {
    private final SubscriptionPolicyProperties properties;
    private final MeterRegistry metrics;
    private final Instant processStartedAt = Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime());

    public SubscriptionObservationDto snapshot() {
        var subscription = new ArrayList<SubscriptionCounter>();
        for (ErrorCode reason : List.of(ErrorCode.FEATURE_NOT_INCLUDED, ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED,
                ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE)) {
            for (String target : List.of("AI_AGENT", "AI_VISION", "ACTIVE_CATTLE", "WORKER_SEATS")) {
                var counters = metrics.find("smartcattle.subscription.would_deny")
                        .tags("reason", reason.name(), "target", target).counters();
                if (!counters.isEmpty()) subscription.add(new SubscriptionCounter(reason, target,
                        counters.stream().mapToDouble(Counter::count).sum()));
            }
        }
        var aiUsage = new ArrayList<AiUsageCounter>();
        for (ErrorCode reason : List.of(ErrorCode.FEATURE_NOT_INCLUDED, ErrorCode.AI_USAGE_LIMIT_EXCEEDED,
                ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE)) {
            for (String meter : List.of("AGENT", "VISION")) {
                var counters = metrics.find("smartcattle.ai.usage.would_deny")
                        .tags("reason", reason.name(), "meter", meter).counters();
                if (!counters.isEmpty()) aiUsage.add(new AiUsageCounter(reason, meter,
                        counters.stream().mapToDouble(Counter::count).sum()));
            }
        }
        return new SubscriptionObservationDto(properties.mode(), processStartedAt, Instant.now(), Scope.PROCESS_LOCAL,
                List.copyOf(subscription), List.copyOf(aiUsage));
    }
}
