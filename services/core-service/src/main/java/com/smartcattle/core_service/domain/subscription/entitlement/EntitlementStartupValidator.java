package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
@RequiredArgsConstructor
public class EntitlementStartupValidator implements InitializingBean {
    private final SubscriptionPolicyProperties properties;
    private final JdbcTemplate jdbc;

    @Override
    public void afterPropertiesSet() {
        if (properties.mode() == EnforcementMode.ENFORCE
                && !Long.valueOf(1).equals(jdbc.queryForObject("SELECT count(*) FROM owner_free_offer", Long.class))) {
            throw new IllegalStateException("Subscription ENFORCE requires one published Free formula");
        }
    }
}
