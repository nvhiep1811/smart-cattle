package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.ReadinessReport;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties.MaintenanceAction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;

/** Explicit operator maintenance is separate from normal startup and enforcement activation. */
@RequiredArgsConstructor
@Slf4j
@Component
@DependsOnDatabaseInitialization
public class EntitlementStartupValidator implements InitializingBean {
    private final SubscriptionPolicyProperties properties;
    private final EntitlementReadinessService readiness;
    private final LegacyEntitlementReviewService legacy;

    @Override
    public void afterPropertiesSet() {
        MaintenanceAction action = properties.legacyReview();
        if (action != MaintenanceAction.NONE && properties.mode() == EnforcementMode.ENFORCE) {
            throw new IllegalStateException("Run legacy-review separately in OFF/OBSERVE before activating ENFORCE");
        }
        if (action != MaintenanceAction.NONE) {
            var coverage = action == MaintenanceAction.REVIEW ? legacy.review() : legacy.inspect();
            ReadinessReport report = readiness.validate();
            log.info("Subscription rollout ready={} blockerCount={} reasons={} legacyTerms={} dispatchedOrders={}",
                    report.ready(), report.blockers().size(), reasons(report), coverage.termCount(), coverage.dispatchedOrderCount());
        }
        if (properties.mode() == EnforcementMode.ENFORCE) {
            ReadinessReport report = readiness.validate();
            if (!report.ready()) {
                throw new IllegalStateException("Subscription ENFORCE readiness failed: " + reasons(report));
            }
        }
    }

    private String reasons(ReadinessReport report) {
        return report.blockers().stream().map(issue -> issue.reason()).distinct().sorted().limit(32).toList().toString();
    }
}
