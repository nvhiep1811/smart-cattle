package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubscriptionPolicyPropertiesTest {
    @Test
    void missingConfigurationDefaultsToOff() {
        assertThat(bind(Map.of()).mode()).isEqualTo(EnforcementMode.OFF);
    }

    @Test
    void acceptsOnlyExplicitSupportedModes() {
        assertThat(bind(Map.of("app.subscription.entitlements.mode", "OBSERVE")).mode()).isEqualTo(EnforcementMode.OBSERVE);
        assertThat(bind(Map.of("app.subscription.entitlements.mode", "ENFORCE")).mode()).isEqualTo(EnforcementMode.ENFORCE);
        assertThatThrownBy(() -> bind(Map.of("app.subscription.entitlements.mode", "INVALID"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SubscriptionPolicyProperties(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private SubscriptionPolicyProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("app.subscription.entitlements", Bindable.of(SubscriptionPolicyProperties.class));
    }
}
