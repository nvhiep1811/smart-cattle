package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementStartupValidator;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"spring.flyway.default-schema=entitlement_rollout_verify",
        "spring.jpa.properties.hibernate.default_schema=entitlement_rollout_verify",
        "spring.datasource.hikari.schema=entitlement_rollout_verify",
        "app.subscription.entitlements.mode=OFF"})
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class EntitlementRolloutIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired EntitlementReadinessService readiness;
    @Autowired LegacyEntitlementReviewService legacy;

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SubscriptionPolicyProperties.class)
    @Import(EntitlementStartupValidator.class)
    static class StartupProbe {}

    @BeforeEach void unreviewedFixture() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("entitlement_rollout_verify");
        jdbc.update("UPDATE subscription_entitlement_rollout SET legacy_reviewed=false");
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default");
    }

    @Test void offStartsWithoutInventingOrReviewingPolicies() {
        runner("OFF").run(context -> assertThat(context).hasNotFailed());
        assertUntouched();
    }

    @Test void observeStartsWithoutInventingOrReviewingPolicies() {
        runner("OBSERVE").run(context -> assertThat(context).hasNotFailed());
        assertUntouched();
    }

    @Test void invalidModeFailsStartupBinding() {
        runner("UNLIMITED").run(context -> assertThat(context).hasFailed());
        assertUntouched();
    }

    @Test void enforceRejectsUnconfiguredDefaultAtStartup() {
        legacy.review();
        runner("ENFORCE").run(context -> assertThat(context).hasFailed()
                .getFailure().hasStackTraceContaining("UNCONFIGURED_DEFAULT_POLICY"));
    }

    @Test void enforceRejectsUnreviewedLegacyAtStartup() {
        configureDefault();
        runner("ENFORCE").run(context -> assertThat(context).hasFailed()
                .getFailure().hasStackTraceContaining("LEGACY_REVIEW_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout", Boolean.class)).isFalse();
    }

    @Test void enforceRejectsOfferedPlanWithoutPolicyAtStartup() {
        configureDefault(); legacy.review();
        UUID paid = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,status) VALUES (?,?,'Unconfigured offered fixture',10000,'ACTIVE')",
                paid, "ROLLOUT_" + paid);
        runner("ENFORCE").run(context -> assertThat(context).hasFailed()
                .getFailure().hasStackTraceContaining("UNCONFIGURED_OFFERED_POLICY"));
    }

    @Test void enforceStartsOnlyAfterExplicitPoliciesAndReviewedCoverage() {
        configureDefault(); legacy.review();
        runner("ENFORCE").run(context -> assertThat(context).hasNotFailed());
        assertThat(readiness.validate().ready()).isTrue();
    }

    @Test void explicitLegacyReviewInOffModeIsIdempotentAndDoesNotConfigurePolicies() {
        runner("OFF").withPropertyValues("app.subscription.entitlements.legacy-review=REVIEW")
                .run(context -> assertThat(context).hasNotFailed());
        assertThat(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout", Boolean.class)).isTrue();
        runner("OFF").withPropertyValues("app.subscription.entitlements.legacy-review=REVIEW")
                .run(context -> assertThat(context).hasNotFailed());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT entitlement_policy::text FROM service_plans WHERE is_default", String.class)).isNull();
    }

    @Test void legacyReviewCannotBeCombinedWithEnforcementActivation() {
        configureDefault();
        runner("ENFORCE").withPropertyValues("app.subscription.entitlements.legacy-review=REVIEW")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("legacy-review"));
        assertThat(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout", Boolean.class)).isFalse();
    }

    @Test void explicitInspectionReportsBlockersWithoutBackfill(CapturedOutput output) {
        runner("OBSERVE").withPropertyValues("app.subscription.entitlements.legacy-review=INSPECT")
                .run(context -> assertThat(context).hasNotFailed());
        assertUntouched();
        assertThat(output.getAll()).contains("LEGACY_REVIEW_REQUIRED", "UNCONFIGURED_DEFAULT_POLICY");
    }

    @Test void unknownMaintenanceOperationCannotSilentlyStart() {
        runner("OFF").withPropertyValues("app.subscription.entitlements.legacy-review=UNLIMITED")
                .run(context -> assertThat(context).hasFailed());
        assertUntouched();
    }

    private ApplicationContextRunner runner(String mode) {
        return new ApplicationContextRunner().withUserConfiguration(StartupProbe.class)
                .withBean(EntitlementReadinessService.class, () -> readiness)
                .withBean(LegacyEntitlementReviewService.class, () -> legacy)
                .withPropertyValues("app.subscription.entitlements.mode=" + mode);
    }

    private void configureDefault() {
        EntitlementTestFixtures.configure(jdbc, jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class));
    }

    private void assertUntouched() {
        assertThat(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT entitlement_policy::text FROM service_plans WHERE is_default", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Long.class)).isZero();
    }
}
