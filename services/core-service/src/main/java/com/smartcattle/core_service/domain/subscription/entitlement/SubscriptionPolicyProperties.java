package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.subscription.entitlements")
public record SubscriptionPolicyProperties(@DefaultValue("OFF") EnforcementMode mode) {
    public SubscriptionPolicyProperties {
        if (mode == null) throw new IllegalArgumentException("Subscription entitlement mode must be explicit");
    }
}
