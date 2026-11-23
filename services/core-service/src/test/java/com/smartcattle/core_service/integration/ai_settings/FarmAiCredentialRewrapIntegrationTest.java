package com.smartcattle.core_service.integration.ai_settings;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.FarmAiCredentialRewrapService;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class FarmAiCredentialRewrapIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmAiRepository settings;
    @Test void rewrapCasPreservesReplacementAndIsBoundedWithoutChangingPolicy() {
        var oldCipher = new FarmAiCredentialCipher(Map.of("old", new byte[32]), "old");
        var binding = new CredentialBinding(actor.farm(), Provider.OPENAI, UUID.randomUUID(), 1);
        settings.save(binding, oldCipher.encrypt(binding, "old-fixture-key"), actor.user());
        var old = settings.key(actor.farm(), Provider.OPENAI).orElseThrow();
        var replacement = new CredentialBinding(actor.farm(), Provider.OPENAI, binding.credentialId(), 2);
        settings.save(replacement, oldCipher.encrypt(replacement, "new-fixture-key"), actor.user());
        var nextCipher = new FarmAiCredentialCipher(Map.of("old", new byte[32], "new", new byte[32]), "new");
        assertThat(settings.rewrap(old, nextCipher.encrypt(binding, "old-fixture-key"))).isFalse();
        var maintenance = new FarmAiCredentialRewrapService(settings, nextCipher);
        assertThatThrownBy(() -> maintenance.rewrapBatch(201)).isInstanceOf(IllegalArgumentException.class);
        assertThat(maintenance.rewrapBatch(1).rewrapped()).isEqualTo(1);
        var actual = settings.key(actor.farm(), Provider.OPENAI).orElseThrow();
        assertThat(actual.revision()).isEqualTo(2);
        assertThat(settings.policy(actor.farm()).revision()).isZero();
        try (var material = nextCipher.decrypt(actual.binding(), actual.envelope())) { assertThat(material.value()).isEqualTo("new-fixture-key"); }
        assertThat(maintenance.rewrapBatch(1).examined()).isZero();
    }
}
