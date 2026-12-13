package com.smartcattle.core_service.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionJwtKeyTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("prod"))
            .withUserConfiguration(ProductionJwtKey.class);

    @Test
    void requiresAKey() {
        context.run(ctx -> assertThat(ctx).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "too-short", "replace-with-a-random-secret-of-at-least-32-characters",
            "replace-with-random-256bit-plus-jwt-secret", "change_this_to_a_long_random_secret",
            "00000000000000000000000000000000"})
    void refusesExampleAndWeakKeysWithoutEchoingThem(String candidate) {
        context.withPropertyValues("jwt.secret=" + candidate).run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
            if (!candidate.isEmpty()) {
                assertThat(ctx.getStartupFailure()).extracting(Throwable::getCause)
                        .extracting(Throwable::getMessage).asString().doesNotContain(candidate);
            }
        });
    }

    @Test
    void acceptsAnOperatorSuppliedKey() {
        context.withPropertyValues("jwt.secret=" + UUID.randomUUID() + UUID.randomUUID())
                .run(ctx -> assertThat(ctx).hasSingleBean(ProductionJwtKey.class));
    }
}
