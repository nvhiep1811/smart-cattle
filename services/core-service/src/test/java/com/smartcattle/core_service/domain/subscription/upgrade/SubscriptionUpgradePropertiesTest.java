package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class SubscriptionUpgradePropertiesTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SubscriptionUpgradeProperties.class)
    static class Binding { }

    @Test void newFinancialExecutionIsDisabledUnlessExplicitlyConfigured() {
        context.run(application -> {
            assertThat(application).hasNotFailed();
            var properties = application.getBean(SubscriptionUpgradeProperties.class);
            assertThat(properties.enabled()).isFalse();
            assertThat(properties.quoteTtl()).isEqualTo(Duration.ofMinutes(15));
        });
    }

    @Test void operatorCanConfigureAValidBoundedTtl() {
        context.withPropertyValues("app.subscription.upgrades.enabled=true", "app.subscription.upgrades.quote-ttl=PT10M")
                .run(application -> {
                    assertThat(application).hasNotFailed();
                    assertThat(application.getBean(SubscriptionUpgradeProperties.class).enabled()).isTrue();
                    assertThat(application.getBean(SubscriptionUpgradeProperties.class).quoteTtl()).isEqualTo(Duration.ofMinutes(10));
                });
    }

    @Test void unsafeTtlFailsConfigurationRatherThanCreatingUnboundedOffers() {
        for (String ttl : new String[]{"PT0S", "PT59S", "PT61M", "-PT1M"}) {
            context.withPropertyValues("app.subscription.upgrades.quote-ttl=" + ttl).run(application -> assertThat(application).hasFailed());
        }
    }

    @Test void disabledGateChecksOwnerButDoesNotReadOrReserveMoney() {
        var access = mock(FarmBillingAccess.class);
        var basis = mock(UpgradeBasisRepository.class);
        var credits = mock(SubscriptionCreditLedgerRepository.class);
        var orders = mock(SubscriptionOrderRepository.class);
        var policies = mock(PlanPolicyRepository.class);
        var quotes = mock(UpgradeQuoteRepository.class);
        var codec = mock(EntitlementPolicyCodec.class);
        UUID farm = UUID.randomUUID();
        var service = new UpgradeQuoteService(access, basis, credits, orders, policies, codec, quotes,
                new SubscriptionUpgradeProperties(false, Duration.ofMinutes(15)), Clock.systemUTC());
        assertThatThrownBy(() -> service.prepare(farm, "disabled", new UpgradeQuoteRequest(UUID.randomUUID(), 0L)))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(access).lock(farm);
        verifyNoInteractions(basis, credits, orders, policies, codec, quotes);
    }
}
