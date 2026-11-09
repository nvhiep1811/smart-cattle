package com.smartcattle.core_service.integration.ai_settings;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.FarmAiCredentialRewrapService;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.EncryptedCredential;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.ai.credentials.enabled=true", "app.ai.credentials.hybrid-enabled=true"})
class FarmAiSettingsIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Path DIRECTORY = directory();
    private static Path directory() {
        try { var path = Files.createTempDirectory("farm-ai-fixture-"); Files.writeString(path.resolve("key"), Base64.getEncoder().encodeToString(new byte[32])); return path; }
        catch (Exception e) { throw new IllegalStateException("Fixture wrapping key unavailable"); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        registry.add("app.ai.credentials.active-key-id", () -> "current");
        registry.add("app.ai.credentials.key-files.current", () -> DIRECTORY.resolve("key").toString());
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); Files.deleteIfExists(DIRECTORY.resolve("key")); Files.deleteIfExists(DIRECTORY);
    }
    @Autowired FarmAiRepository settings;
    @BeforeEach void clearOwnedCredentialFixtures() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        jdbc.update("DELETE FROM farm_ai_settings_events");
        jdbc.update("DELETE FROM farm_ai_provider_keys");
        jdbc.update("DELETE FROM farm_ai_policies");
    }
    private MockHttpServletRequestBuilder owned(MockHttpServletRequestBuilder request) { return as(request, actor).secure(true); }
    private String settingsPath() { return "/farms/" + actor.farm() + "/ai-settings"; }
    private String keyPath() { return "/farms/" + actor.farm() + "/ai-provider-keys/OPENAI"; }
    private void save(String value, long revision, int expected) throws Exception {
        call(owned(put(keyPath())), Map.of("key", value, "expectedRevision", revision), expected);
    }
    @Test void defaultsAndEncryptedStorageNeverExposeKeyOrEnableByok() throws Exception {
        var initial = call(owned(get(settingsPath())), null, 200).path("data");
        assertThat(initial.path("mode").asString()).isEqualTo("PLATFORM"); assertThat(initial.path("revision").asLong()).isZero();
        save("fixture-private-key", 0, 200);
        var metadata = call(owned(get(settingsPath())), null, 200).path("data");
        assertThat(metadata.path("mode").asString()).isEqualTo("PLATFORM");
        assertThat(metadata.toString()).doesNotContain("fixture-private-key", "ciphertext", "payload", "wrappingKeyId");
        byte[] encrypted = jdbc.queryForObject("SELECT encrypted_key FROM farm_ai_provider_keys WHERE farm_id=?", byte[].class, actor.farm());
        assertThat(new String(encrypted)).doesNotContain("fixture-private-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_settings_events WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void hybridRequiresExplicitConsentAndStalePolicyConflicts() throws Exception {
        save("fixture-private-key", 0, 200);
        call(owned(put(settingsPath())), Map.of("mode", "HYBRID", "expectedRevision", 1, "platformFallbackConsent", false), 400);
        call(owned(put(settingsPath())), Map.of("mode", "HYBRID", "expectedRevision", 1, "platformFallbackConsent", true), 200);
        call(owned(put(settingsPath())), Map.of("mode", "PLATFORM", "expectedRevision", 1), 409);
        assertThat(call(owned(get(settingsPath())), null, 200).at("/data/mode").asString()).isEqualTo("HYBRID");
    }
    @Test void revokeIsIdempotentButCannotEraseReplacementAndDoesNotChangeMode() throws Exception {
        save("fixture-private-key", 0, 200);
        call(owned(put(settingsPath())), Map.of("mode", "BYOK", "expectedRevision", 1), 200);
        call(owned(delete(keyPath()).param("expectedRevision", "1")), null, 200);
        call(owned(delete(keyPath()).param("expectedRevision", "1")), null, 200);
        assertThat(jdbc.queryForObject("SELECT encrypted_key IS NULL FROM farm_ai_provider_keys WHERE farm_id=?", Boolean.class, actor.farm())).isTrue();
        assertThat(call(owned(get(settingsPath())), null, 200).at("/data/mode").asString()).isEqualTo("BYOK");
        save("replacement-private-key", 2, 200);
        call(owned(delete(keyPath()).param("expectedRevision", "1")), null, 409);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_ai_provider_keys WHERE farm_id=?", String.class, actor.farm())).isEqualTo("CONFIGURED");
    }
    @Test void foreignWorkerRevokedOwnerAndSelectorMismatchAreDenied() throws Exception {
        var foreign = owner();
        call(as(get(settingsPath()), foreign).header("X-Farm-Id", actor.farm()), null, 400);
        call(get(settingsPath()).header("Authorization", foreign.bearer()).header("X-Farm-Id", actor.farm()), null, 403);
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        call(owned(get(settingsPath())), null, 403); save("fixture-private-key", 0, 403);
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER',status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        call(owned(get(settingsPath())), null, 403);
    }
    @Test void invalidKeyProviderExtraPropertiesPlaintextAndOversizedBodyAreRejected() throws Exception {
        save("bad\nkey", 0, 400); save("x".repeat(4097), 0, 400);
        call(owned(put(keyPath().replace("OPENAI", "CUSTOM"))), Map.of("key", "fixture-key", "expectedRevision", 0), 400);
        call(owned(put(keyPath())), Map.of("key", "fixture-key", "expectedRevision", 0, "endpoint", "http://localhost"), 400);
        call(as(put(keyPath()), actor), Map.of("key", "fixture-key", "expectedRevision", 0), 400);
        call(owned(put(keyPath())), Map.of("key", "x".repeat(9000), "expectedRevision", 0), 413);
    }
    @Test void rewrapChangesEnvelopeNotPayerAndCannotResurrectConcurrentRevocation() throws Exception {
        save("fixture-private-key", 0, 200);
        var before = settings.key(actor.farm(), Provider.OPENAI).orElseThrow();
        var nextCipher = new FarmAiCredentialCipher(Map.of("current", new byte[32], "next", new byte[32]), "next");
        var service = new FarmAiCredentialRewrapService(settings, nextCipher);
        assertThat(service.rewrapBatch(200).rewrapped()).isEqualTo(1);
        var after = settings.key(actor.farm(), Provider.OPENAI).orElseThrow();
        assertThat(after.revision()).isEqualTo(before.revision()); assertThat(after.envelope().wrappingKeyId()).isEqualTo("next");
        call(owned(delete(keyPath()).param("expectedRevision", "1")), null, 200);
        assertThat(settings.rewrap(before, after.envelope())).isFalse();
        assertThat(settings.key(actor.farm(), Provider.OPENAI).orElseThrow().envelope()).isNull();
    }
}
