package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Durable consent/current-rights, not a substitute for existing native OAuth transport tests. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MembershipProtocolRevocationIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String CLIENT = "fixture-public-client";
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmMembershipRepository memberships;
    @Autowired AuthService auth;
    @Autowired PasswordService passwords;
    @Autowired MembershipSessionAccess sessions;

    @Test void oldMcpGrantCannotBypassFarmSignoutEvenAfterAnotherDeviceLogsIn() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        long origin = login(worker.user());
        var farmA = grant(worker.user(), a.farm(), origin);
        var farmB = grant(worker.user(), b.farm(), origin);
        var access = access(Set.of(a.farm(), b.farm()));
        assertThat(access.authorize(farmA).context().farmId()).isEqualTo(a.farm());
        mvc.perform(post("/farms/{farm}/workers/{member}/sign-out", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk());
        assertThatThrownBy(() -> access.authorize(farmA)).isInstanceOf(AppException.class);
        assertThat(access.authorize(farmB).context().farmId()).isEqualTo(b.farm());

        long fresh = login(worker.user());
        assertThat(fresh).isGreaterThan(origin);
        assertThatThrownBy(() -> access.authorize(farmA)).isInstanceOf(AppException.class);
        assertThat(access.authorize(grant(worker.user(), a.farm(), fresh)).context().farmId()).isEqualTo(a.farm());
    }

    private long login(UUID user) {
        String password = "FixturePrivatePass123!";
        if (!passwords.matches(password, users.findById(user).orElseThrow().getPassword()))
            jdbc.update("UPDATE users SET password=? WHERE id=?", passwords.encode(password), user);
        var request = new PasswordLoginRequest();
        request.setUsernameOrEmail(users.findById(user).orElseThrow().getUsername()); request.setPassword(password);
        auth.passwordLogin(request);
        return jdbc.queryForObject("SELECT authentication_generation FROM users WHERE id=?", Long.class, user);
    }

    private VerifiedToken grant(UUID user, UUID farm, long generation) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at,authentication_generation)
                VALUES (?,?,?,?,'mcp.read',0,?,?,?)
                """, id, user, farm, CLIENT, Timestamp.from(now), Timestamp.from(now.plusSeconds(300)), generation);
        return new VerifiedToken(id, user, CLIENT, Set.of("mcp.read"), 0);
    }

    private McpGrantAccessService access(Set<UUID> farms) {
        McpClientRegistry clients = new McpClientRegistry() {
            @Override public boolean isRegistered(String clientId) { return CLIENT.equals(clientId); }
            @Override public Set<String> permittedScopes(String clientId) {
                return isRegistered(clientId) ? Set.of("mcp.read", "mcp.propose") : Set.of();
            }
        };
        return new McpGrantAccessService(new McpGrantRepository(jdbc), users, memberships,
                new McpAccessProperties(farms, Duration.ofDays(1)), clients, Clock.systemUTC(), sessions);
    }
}
