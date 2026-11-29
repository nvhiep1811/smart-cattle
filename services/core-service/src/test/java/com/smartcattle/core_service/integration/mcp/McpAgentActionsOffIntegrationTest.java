package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpToolAdapter;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real Agent actions flag OFF, while independently enabled MCP proposals still use the same business path. */
class McpAgentActionsOffIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static Path keyFile;
    @Autowired McpToolAdapter adapter;
    @MockitoBean McpAccessProperties access;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        keyFile = Files.createTempFile("mcp-agent-off-test-", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("APP_AGENT_ACTIONS_ENABLED", () -> false);
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.mcp.proposals.write-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> "https://core.example.test/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", () -> "https://core.example.test");
        properties.add("app.mcp.oauth.resource", () -> "https://core.example.test/mcp");
        properties.add("app.mcp.oauth.signing-key-file", keyFile::toString);
        properties.add("app.mcp.oauth.key-id", () -> "agent-off-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> "agent-off-fixture");
        properties.add("app.mcp.oauth.clients[0].name", () -> "Agent off fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.propose");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception { SCHEMA.drop(jdbc); if (keyFile != null) Files.deleteIfExists(keyFile); }
    private RequestPostProcessor publicHost() {
        return request -> { request.setServerName("core.example.test"); request.setServerPort(443); request.setSecure(true); request.setScheme("https"); return request; };
    }
    @Test void agentActionsAndCapabilityOffDoNotGateMcpCreationOrHumanExecution() throws Exception {
        when(access.allowedFarms()).thenReturn(Set.of(actor.farm())); policy(0, false);
        UUID barn = UUID.randomUUID(), grant = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", barn, actor.farm(), "Off fixture barn");
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'agent-off-fixture','mcp.propose',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) VALUES (?,?,?,'kg',1,1,'ACTIVE')", feed, actor.farm(), "Off fixture feed");
        var context = McpTransportContext.create(Map.of(McpToolAdapter.BINDING, new VerifiedToken(grant, actor.user(), "agent-off-fixture", Set.of("mcp.propose"), 0),
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
        var spec = adapter.specifications(new JacksonMcpJsonMapper(json)).stream().filter(tool -> tool.tool().name().equals("feeding_log_propose_create")).findFirst().orElseThrow();
        var proposed = spec.callHandler().apply(context, toolRequest("feeding_log_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments",
                Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "actualQuantity", 2, "fedAt", LocalDateTime.now().minusMinutes(1).withNano(0).toString()))));
        assertThat(proposed.isError()).isFalse(); String id = json.valueToTree(proposed.structuredContent()).path("proposalId").asString();
        call(as(post("/agent/action-proposals/{id}/confirm", id), actor), null, 503);
        var login = mvc.perform(get("/mcp/login").with(publicHost())).andExpect(status().isOk()).andReturn();
        var csrf = (CsrfToken) login.getRequest().getAttribute(CsrfToken.class.getName()); var session = (MockHttpSession) login.getRequest().getSession();
        var logged = mvc.perform(post("/mcp/login").with(publicHost()).session(session).param(csrf.getParameterName(), csrf.getToken())
                .param("username", jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user())).param("password", "StrongPass!123"))
                .andExpect(status().is3xxRedirection()).andReturn();
        session = (MockHttpSession) logged.getRequest().getSession();
        var page = mvc.perform(get("/approvals/mcp/{id}", id).with(publicHost()).session(session)).andExpect(status().isOk()).andReturn();
        csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        mvc.perform(post("/approvals/mcp/{id}/approve", id).with(publicHost()).session(session).param(csrf.getParameterName(), csrf.getToken())).andExpect(status().isSeeOther());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_feed_logs WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
