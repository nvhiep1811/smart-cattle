package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.subscription.upgrades")
public record SubscriptionUpgradeProperties(@DefaultValue("false") boolean enabled,
        @DefaultValue("PT15M") Duration quoteTtl) {
    public SubscriptionUpgradeProperties {
        if (quoteTtl == null || quoteTtl.compareTo(Duration.ofMinutes(1)) < 0 || quoteTtl.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("Upgrade quote TTL must be between one and sixty minutes");
        }
    }
}
