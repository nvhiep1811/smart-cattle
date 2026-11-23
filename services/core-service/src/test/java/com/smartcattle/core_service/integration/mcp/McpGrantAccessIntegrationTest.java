package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

/** Tests durable grant/current-rights only; token signature verification is a separate transport gate. */
class McpGrantAccessIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String CLIENT = "fixture-public-client";
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired UserRepository users;
    @Autowired FarmMembershipRepository memberships;
    @Autowired MembershipSessionAccess sessions;

    private McpGrantRepository grants() { return new McpGrantRepository(jdbc); }
    private McpGrantAccessService access(Set<UUID> farms) {
        var clients = new McpClientRegistry() {
            @Override public boolean isRegistered(String clientId) { return CLIENT.equals(clientId); }
            @Override public Set<String> permittedScopes(String clientId) { return isRegistered(clientId) ? Set.of("mcp.read", "mcp.propose") : Set.of(); }
        };
        return new McpGrantAccessService(grants(), users, memberships,
                new McpAccessProperties(farms, Duration.ofDays(1)), clients, Clock.systemUTC(), sessions);
    }
    private Grant fixture(Actor owner, Set<String> scopes) {
        var grant = new Grant(UUID.randomUUID(), owner.user(), owner.farm(), CLIENT, scopes,
                0, Instant.now().minusSeconds(1), Instant.now().plusSeconds(300), null);
        grants().insert(grant);
        return grant;
    }
    private VerifiedToken token(Grant grant) {
        return new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), grant.scopes(), grant.userTokenVersion());
    }
    @Test void emptyOperatorAllowlistDeniesEvenAnOtherwiseValidGrant() {
        var grant = fixture(actor, Set.of("mcp.read"));
        assertThatThrownBy(() -> access(Set.of()).authorize(token(grant))).isInstanceOf(AppException.class);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void validGrantBindsOnlyItsFarmAndDoesNotUseInferenceQuota() {
        var grant = fixture(actor, Set.of("mcp.read"));
        var authorized = access(Set.of(actor.farm())).authorize(token(grant));
        assertThat(authorized.context().farmId()).isEqualTo(actor.farm());
        assertThat(authorized.context().actorId()).isEqualTo(actor.user());
        assertThat(authorized.context().scopes()).containsExactly("mcp.read");
        Instant storedExpiry = jdbc.queryForObject("SELECT expires_at FROM mcp_grants WHERE id=?", Timestamp.class, grant.id()).toInstant();
        assertThat(authorized).hasFieldOrPropertyWithValue("grantExpiresAt", storedExpiry);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void foreignSubjectClientAndScopeEscalationAreDenied() {
        var grant = fixture(actor, Set.of("mcp.read"));
        var service = access(Set.of(actor.farm()));
        for (var spoof : Set.of(
                new VerifiedToken(grant.id(), UUID.randomUUID(), CLIENT, grant.scopes(), 0),
                new VerifiedToken(grant.id(), actor.user(), "other-client", grant.scopes(), 0),
                new VerifiedToken(grant.id(), actor.user(), CLIENT, Set.of("mcp.read", "mcp.propose"), 0),
                new VerifiedToken(grant.id(), actor.user(), CLIENT, Set.of("admin"), 0))) {
            assertThatThrownBy(() -> service.authorize(spoof)).isInstanceOf(AppException.class);
        }
    }
    @Test void membershipFarmAccountAndTokenVersionChangesInvalidatePreviouslyGrantedAccess() {
        var grant = fixture(actor, Set.of("mcp.read"));
        var service = access(Set.of(actor.farm()));
        service.authorize(token(grant));
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        assertThatThrownBy(() -> service.authorize(token(grant))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", actor.farm());
        assertThatThrownBy(() -> service.authorize(token(grant))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", actor.farm());
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", actor.user());
        assertThatThrownBy(() -> service.authorize(token(grant))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE users SET enabled=true,token_version=token_version+1 WHERE id=?", actor.user());
        assertThatThrownBy(() -> service.authorize(token(grant))).isInstanceOf(AppException.class);
    }
    @Test void expiryRevocationAndClientRemovalAreImmediateAndDurable() {
        var grant = fixture(actor, Set.of("mcp.read"));
        var service = access(Set.of(actor.farm()));
        service.authorize(token(grant));
        assertThat(grants().revoke(grant.id(), actor.user(), Instant.now())).isTrue();
        assertThat(new McpGrantRepository(jdbc).find(grant.id()).orElseThrow().revokedAt()).isNotNull();
        assertThatThrownBy(() -> service.authorize(token(grant))).isInstanceOf(AppException.class);
        var expired = new Grant(UUID.randomUUID(), actor.user(), actor.farm(), CLIENT, Set.of("mcp.read"),
                0, Instant.now().minusSeconds(300), Instant.now().minusSeconds(1), null);
        grants().insert(expired);
        assertThatThrownBy(() -> service.authorize(token(expired))).isInstanceOf(AppException.class);
        var active = fixture(actor, Set.of("mcp.read"));
        var removedClient = new McpGrantAccessService(grants(), users, memberships,
                new McpAccessProperties(Set.of(actor.farm()), Duration.ofDays(1)), client -> false, Clock.systemUTC(), sessions);
        assertThatThrownBy(() -> removedClient.authorize(token(active))).isInstanceOf(AppException.class);
        assertThat(grants().revoke(active.id(), UUID.randomUUID(), Instant.now())).isFalse();
    }
}
