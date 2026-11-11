package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SubscriptionUpgradeConfiguration {
    @Bean("subscriptionUpgradeClock") Clock subscriptionUpgradeClock() { return Clock.systemUTC(); }
}
