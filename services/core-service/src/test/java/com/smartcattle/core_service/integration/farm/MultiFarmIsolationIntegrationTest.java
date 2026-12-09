package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture.Actor;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** One owner, distinct farms: these cases cannot be substituted by two unrelated owners. */
@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.ai.credentials.enabled=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MultiFarmIsolationIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Path DIRECTORY = directory();
    private static Path directory() {
        try {
            Path path = Files.createTempDirectory("multi-farm-test-key-");
            Files.writeString(path.resolve("key"), Base64.getEncoder().encodeToString(new byte[32]));
            return path;
        } catch (Exception failure) { throw new IllegalStateException("Fixture wrapping key unavailable", failure); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        registry.add("app.ai.credentials.active-key-id", () -> "fixture");
        registry.add("app.ai.credentials.key-files.fixture", () -> DIRECTORY.resolve("key").toString());
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        try { SCHEMA.drop(jdbc); }
        finally { Files.deleteIfExists(DIRECTORY.resolve("key")); Files.deleteIfExists(DIRECTORY); }
    }
    @Autowired FarmMembershipRepository memberships;
    @Autowired MembershipSessionAccess sessions;

    @Test void ownerCanEditEitherFarmButSelectorsAndForeignUsersCannotCrossBoundaries() throws Exception {
        Actor first = paidOwner(2), second = created(first), foreign = actor("FARM_OWNER");
        mvc.perform(patch("/farms/{id}", second.farm()).header("Authorization", first.bearer())
                .header("X-Farm-Id", second.farm()).contentType("application/json").content("{\"name\":\"Changed B\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Changed B"));
        mvc.perform(get("/farms/{id}", first.farm()).header("Authorization", first.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Original farm"));
        mvc.perform(get("/farms/{id}", second.farm()).header("Authorization", first.bearer())
                .header("X-Farm-Id", first.farm())).andExpect(status().isBadRequest());
        mvc.perform(get("/farms/{id}", second.farm()).header("Authorization", foreign.bearer()))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=?", Integer.class,
                second.farm())).isEqualTo(1);
        mvc.perform(get("/auth/me").header("Authorization", first.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.memberships.length()").value(2))
                .andExpect(jsonPath("$.data.memberships[?(@.farmId == '" + second.farm() + "')].role").value("FARM_OWNER"));
    }

    @Test void sameMobileInstallationRequiresSeparateMembershipBoundSyncDevices() throws Exception {
        Actor first = paidOwner(2), second = created(first);
        String body = "{\"installationId\":\"" + UUID.randomUUID() + "\",\"platform\":\"ANDROID\",\"appVersion\":\"fixture\"}";
        var a = data(mvc.perform(post("/sync/devices").header("Authorization", first.bearer())
                .header("X-Farm-Id", first.farm()).contentType("application/json").content(body)).andExpect(status().isOk()));
        var b = data(mvc.perform(post("/sync/devices").header("Authorization", first.bearer())
                .header("X-Farm-Id", second.farm()).contentType("application/json").content(body)).andExpect(status().isOk()));
        assertThat(a.path("id").asString()).isNotEqualTo(b.path("id").asString());
        mvc.perform(post("/sync/devices/{id}/revoke", a.path("id").asString()).header("Authorization", first.bearer())
                .header("X-Farm-Id", second.farm())).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_devices WHERE status='ACTIVE' AND id IN (?,?)",
                Integer.class, UUID.fromString(a.path("id").asString()), UUID.fromString(b.path("id").asString()))).isEqualTo(2);
    }

    @Test void creationKeepsAiCredentialsIsolatedAndSharesAccountUsage() throws Exception {
        Actor first = paidOwner(2);
        mvc.perform(put("/farms/{id}/ai-provider-keys/OPENAI", first.farm()).secure(true)
                .header("Authorization", first.bearer()).contentType("application/json")
                .content("{\"key\":\"synthetic-fixture-key-not-a-provider-secret\",\"expectedRevision\":0}"))
                .andExpect(status().isOk());
        mvc.perform(put("/farms/{id}/ai-settings", first.farm()).secure(true)
                .header("Authorization", first.bearer()).contentType("application/json")
                .content("{\"mode\":\"BYOK\",\"expectedRevision\":1,\"platformFallbackConsent\":false}"))
                .andExpect(status().isOk());
        jdbc.update("""
                INSERT INTO farm_ai_usage_buckets(farm_id,meter,period_start,period_end,used,reserved)
                VALUES (?,'AGENT',date_trunc('month',CURRENT_TIMESTAMP AT TIME ZONE 'UTC') AT TIME ZONE 'UTC',
                (date_trunc('month',CURRENT_TIMESTAMP AT TIME ZONE 'UTC')+INTERVAL '1 month') AT TIME ZONE 'UTC',1,0)
                """, first.farm());
        Actor second = created(first);
        mvc.perform(get("/farms/{id}/ai-settings", second.farm()).header("Authorization", first.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.mode").value("PLATFORM"))
                .andExpect(jsonPath("$.data.revision").value(0)).andExpect(jsonPath("$.data.credentials").isEmpty());
        mvc.perform(get("/farms/{id}/subscription/entitlements", first.farm()).header("Authorization", first.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.aiUsage.meters[?(@.meter == 'AGENT')].used").value(1));
        mvc.perform(get("/farms/{id}/subscription/entitlements", second.farm()).header("Authorization", first.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.aiUsage.meters[?(@.meter == 'AGENT')].used").value(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Integer.class, second.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_provider_keys WHERE farm_id=?", Integer.class,
                second.farm())).isZero();
    }

    @Test void mcpGrantAndOperatorAllowlistRemainBoundToOneFarmDespiteSharedOwnership() throws Exception {
        Actor first = paidOwner(2), second = created(first);
        var repository = new McpGrantRepository(jdbc);
        var clients = new McpClientRegistry() {
            @Override public boolean isRegistered(String id) { return "multi-farm-fixture".equals(id); }
            @Override public Set<String> permittedScopes(String id) { return isRegistered(id) ? Set.of("mcp.read") : Set.of(); }
        };
        var a = new Grant(UUID.randomUUID(), first.user(), first.farm(), "multi-farm-fixture", Set.of("mcp.read"),
                0, Instant.now().minusSeconds(1), Instant.now().plusSeconds(300), null);
        repository.insert(a);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE farm_id=?", Integer.class,
                second.farm())).isZero();
        var b = new Grant(UUID.randomUUID(), first.user(), second.farm(), "multi-farm-fixture", Set.of("mcp.read"),
                0, Instant.now().minusSeconds(1), Instant.now().plusSeconds(300), null);
        repository.insert(b);
        var both = new McpGrantAccessService(repository, users, memberships,
                new McpAccessProperties(Set.of(first.farm(), second.farm()), Duration.ofDays(1)), clients, Clock.systemUTC(), sessions);
        assertThat(both.authorize(token(a)).context().farmId()).isEqualTo(first.farm());
        assertThat(both.authorize(token(b)).context().farmId()).isEqualTo(second.farm());
        var onlyA = new McpGrantAccessService(repository, users, memberships,
                new McpAccessProperties(Set.of(first.farm()), Duration.ofDays(1)), clients, Clock.systemUTC(), sessions);
        assertThatThrownBy(() -> onlyA.authorize(token(b))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", first.farm());
        assertThatThrownBy(() -> both.authorize(token(a))).isInstanceOf(AppException.class);
        assertThat(both.authorize(token(b)).context().farmId()).isEqualTo(second.farm());
    }

    private VerifiedToken token(Grant grant) {
        return new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), grant.scopes(), grant.userTokenVersion());
    }
}
