package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties("app.subscription.entitlements")
public record SubscriptionPolicyProperties(@DefaultValue("OFF") EnforcementMode mode,
        @DefaultValue("NONE") MaintenanceAction legacyReview) {
    public enum MaintenanceAction { NONE, INSPECT, REVIEW }

    public SubscriptionPolicyProperties(EnforcementMode mode) {
        this(mode, MaintenanceAction.NONE);
    }

    @ConstructorBinding
    public SubscriptionPolicyProperties {
        if (mode == null) throw new IllegalArgumentException("Subscription entitlement mode must be explicit");
        if (legacyReview == null) throw new IllegalArgumentException("Subscription legacy review action must be explicit");
    }
}
