package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class UpgradePaymentTimeTest {
    @Test void explicitOffsetDoesNotDependOnHostOrOperatorTimezone() {
        var times=new UpgradePaymentTime(new UpgradePaymentTimeProperties(Map.of("merchant","Europe/Paris")));
        assertThat(times.parse("merchant","2026-11-10T12:30:00+07:00").orElseThrow().at()).isEqualTo(Instant.parse("2026-11-10T05:30:00Z"));
        assertThat(times.parse("other","2026-11-10T01:30:00-04:00").orElseThrow().at()).isEqualTo(Instant.parse("2026-11-10T05:30:00Z"));
    }

    @Test void localTimeRequiresAnExplicitChannelSpecificOperatorConvention() {
        var times=new UpgradePaymentTime(new UpgradePaymentTimeProperties(Map.of("fixture","Asia/Ho_Chi_Minh")));
        assertThat(times.parse("fixture","2026-11-10 12:30:00").orElseThrow().at()).isEqualTo(Instant.parse("2026-11-10T05:30:00Z"));
        assertThat(times.parse("other","2026-11-10 12:30:00")).isEmpty();
        assertThat(times.parse("fixture","2026-11-10 12:30:00").orElseThrow().zone()).isEqualTo("Asia/Ho_Chi_Minh");
    }

    @ParameterizedTest
    @ValueSource(strings={"2026-03-08 02:30:00","2026-11-01 01:30:00"})
    void ambiguousOrNonexistentWallTimeIsNotProof(String raw) {
        var times=new UpgradePaymentTime(new UpgradePaymentTimeProperties(Map.of("fixture","America/New_York")));
        assertThat(times.parse("fixture",raw)).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings={"2026-02-30T05:00:00Z","2026-02-30 05:00:00","2026-11-10","1731223800","bad","2026-11-10T05:00:00Z trailing"})
    void malformedOrMissingTimeNeverFallsBackToNow(String raw) {
        var times=new UpgradePaymentTime(new UpgradePaymentTimeProperties(Map.of("fixture","UTC")));
        assertThat(times.parse("fixture",raw)).isEmpty();
    }

    @Configuration(proxyBeanMethods=false)
    @EnableConfigurationProperties(UpgradePaymentTimeProperties.class)
    static class Binding { }

    @Test void defaultConfigurationDoesNotGuessAProviderLocalTimezone() {
        new ApplicationContextRunner().withUserConfiguration(Binding.class).run(application -> {
            assertThat(application).hasNotFailed();
            assertThat(application.getBean(UpgradePaymentTimeProperties.class).localZones()).isEmpty();
        });
    }

    @Test void invalidConfiguredTimezoneFailsStartupRatherThanChangingPaymentTime() {
        new ApplicationContextRunner().withUserConfiguration(Binding.class)
                .withPropertyValues("app.subscription.upgrades.payment-time.local-zones.fixture=Not/AZone")
                .run(application -> assertThat(application).hasFailed());
    }
}
