package com.smartcattle.core_service.integration.ai;

import java.util.HashMap;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** No Spring context, network connection, container, or provider is started. */
class AiProviderConnectionIsolationTest {
    @Test void explicitAlternateTargetIsPinnedBeforeAnyConnection() throws Exception {
        Map<String, Supplier<Object>> properties = new HashMap<>();
        String schema = "agent_quota_it_" + "b".repeat(32);
        var method = Arrays.stream(AiProviderEndToEndIntegrationTest.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals("bindDedicatedConnections") && candidate.getParameterCount() == 6)
                .findFirst();
        assertThat(method).as("Dedicated connection binding must accept an explicitly validated test URL").isPresent();
        DynamicPropertyRegistry registry = properties::put;
        method.orElseThrow().invoke(null, registry, "fixture-user", "fixture-password", null, schema,
                "jdbc:postgresql://localhost:15432/smartcattle_test");
        for (String key : new String[]{"spring.datasource.url", "spring.datasource.hikari.jdbc-url", "spring.flyway.url"}) {
            assertThat(properties.get(key).get()).isEqualTo("jdbc:postgresql://localhost:15432/smartcattle_test?currentSchema=" + schema);
        }
    }
    @Test
    void datasourceHikariFlywayAndRedisArePinnedBeforeContextStartup() {
        Map<String, Supplier<Object>> properties = new HashMap<>();
        String schema = "agent_quota_it_" + "a".repeat(32);
        AiProviderEndToEndIntegrationTest.bindDedicatedConnections(properties::put, "fixture-user", "fixture-password", null, schema);
        for (String key : new String[]{"spring.datasource.url", "spring.datasource.hikari.jdbc-url", "spring.flyway.url"}) {
            assertThat(properties.get(key).get()).isEqualTo("jdbc:postgresql://localhost:55432/smartcattle_test?currentSchema=" + schema);
        }
        for (String key : new String[]{"spring.datasource.username", "spring.datasource.hikari.username", "spring.flyway.user"}) {
            assertThat(properties.get(key).get()).isEqualTo("fixture-user");
        }
        for (String key : new String[]{"spring.datasource.password", "spring.datasource.hikari.password", "spring.flyway.password"}) {
            assertThat(properties.get(key).get()).isEqualTo("fixture-password");
        }
        assertThat(properties).doesNotContainKey("spring.data.redis.url");
        assertThat(properties.get("spring.data.redis.host").get()).isEqualTo("localhost");
        assertThat(properties.get("spring.data.redis.port").get()).isEqualTo(16379);
        assertThat(properties.get("spring.data.redis.database").get()).isEqualTo(15);
    }

    @Test
    void dedicatedRedisFactoryIsAcceptedWithoutConnecting() {
        AiProviderEndToEndIntegrationTest.assertDedicatedRedis(template("localhost", 16379, 15));
    }

    @ParameterizedTest
    @CsvSource({"localhost,6379,15", "localhost,16379,0", "other-host,16379,15"})
    void anotherRedisTargetIsRejectedBeforeAnyFixtureWriteOrCleanup(String host, int port, int database) {
        assertThatThrownBy(() -> AiProviderEndToEndIntegrationTest.assertDedicatedRedis(template(host, port, database)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("Effective Redis must be standalone");
    }

    private static StringRedisTemplate template(String host, int port, int database) {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
        configuration.setDatabase(database);
        StringRedisTemplate redis = new StringRedisTemplate();
        redis.setConnectionFactory(new LettuceConnectionFactory(configuration));
        return redis;
    }
}
