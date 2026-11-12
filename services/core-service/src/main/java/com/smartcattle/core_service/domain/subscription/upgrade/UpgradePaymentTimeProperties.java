package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.ZoneId;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Operator-confirmed conventions only. Empty means local provider time is not usable proof. */
@ConfigurationProperties("app.subscription.upgrades.payment-time")
public record UpgradePaymentTimeProperties(Map<String,String> localZones) {
    public UpgradePaymentTimeProperties {
        localZones=localZones==null?Map.of():Map.copyOf(localZones);
        localZones.forEach((channel,zone) -> {
            if (!channel.matches("[A-Za-z0-9._:-]{1,128}")) throw new IllegalArgumentException("Invalid payment channel");
            ZoneId.of(zone);
        });
    }
}
