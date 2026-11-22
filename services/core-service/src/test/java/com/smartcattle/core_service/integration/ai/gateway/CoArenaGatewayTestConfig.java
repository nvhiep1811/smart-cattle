package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Route;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in test configuration pointing the package-private gateway test seam at CoArena. */
@TestConfiguration(proxyBeanMethods = false)
public class CoArenaGatewayTestConfig {
    private static final String COARENA_ENDPOINT = "https://coarena.ai/api/v1";

    static String requireDedicatedApiKey(Function<String, String> environment) {
        String key = environment.apply("COARENA_API_KEY");
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("COARENA_API_KEY is required for the opt-in CoArena evaluation");
        }
        return key.strip();
    }

    @Bean
    FlywayMigrationStrategy coArenaEvalReadiness() {
        return flyway -> {
            DedicatedTestDatabase.requireConfiguredTarget();
            assertThat(flyway.getConfiguration().getDefaultSchema()).matches("agent_quota_it_[a-f0-9]{32}");
            flyway.migrate();
            JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
            jdbc.queryForList("SELECT id FROM service_plans WHERE is_default OR (status='ACTIVE' AND price>0)", UUID.class)
                    .forEach(plan -> jdbc.update("""
                            UPDATE service_plans SET entitlement_policy=
                                '{"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION"],
                                  "limits":{"activeCattle":250,"workerSeats":100,"aiAgentMonthly":5000,"aiVisionMonthly":50}}'::jsonb,
                                entitlement_policy_revision=1 WHERE id=?
                            """, plan));
            new LegacyEntitlementReviewService(new LegacyEntitlementReviewRepository(jdbc), new EntitlementPolicyCodec()).review();
        };
    }

    @Bean(destroyMethod = "close")
    @Primary
    SpringAiProviderModels coArenaProviderModels(PlatformCredentialResolver credentials, AiGatewayProperties properties) {
        List<Route> distinctRoutes = properties.getRoutes().values().stream()
                .flatMap(List::stream)
                .distinct()
                .toList();
        return new SpringAiProviderModels(credentials, distinctRoutes, Map.of(Provider.OPENAI, COARENA_ENDPOINT));
    }

    @Bean(destroyMethod = "close")
    @Primary
    AiProviderModelRegistry coArenaModelRegistry(AiCredentialResolver credentials, SpringAiProviderModels models) {
        return new AiProviderModelRegistry(credentials, models, Map.of(Provider.OPENAI, COARENA_ENDPOINT));
    }
}
