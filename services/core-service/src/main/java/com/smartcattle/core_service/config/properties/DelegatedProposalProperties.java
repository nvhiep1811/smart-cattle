package com.smartcattle.core_service.config.properties;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Operator gates remain independent; draining creation must not silently enable or downgrade decisions. */
@ConfigurationProperties("app.proposals.delegated")
public record DelegatedProposalProperties(boolean creationEnabled, boolean decisionsEnabled,
        Integer requesterPendingCap, Integer farmPendingCap, Duration lockTimeout, Duration ttl) {
    public DelegatedProposalProperties {
        requesterPendingCap = requesterPendingCap == null ? 20 : requesterPendingCap;
        farmPendingCap = farmPendingCap == null ? 200 : farmPendingCap;
        lockTimeout = lockTimeout == null ? Duration.ofSeconds(5) : lockTimeout;
        ttl = ttl == null ? Duration.ofHours(24) : ttl;
        if (requesterPendingCap < 1 || requesterPendingCap > 20 || farmPendingCap < requesterPendingCap || farmPendingCap > 200
                || lockTimeout.compareTo(Duration.ofMillis(1)) < 0 || lockTimeout.compareTo(Duration.ofSeconds(5)) > 0
                || ttl.compareTo(Duration.ofMillis(1)) < 0 || ttl.compareTo(Duration.ofHours(24)) > 0)
            throw new IllegalArgumentException("Delegated proposal limits exceed the approved bounds");
    }
}
