package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.mcp.NativeBrowserFixture;
import org.junit.jupiter.api.AutoClose;

import com.smartcattle.core_service.integration.mcp.McpToolAdapter;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.time.Duration;
import java.math.BigDecimal;
import java.time.Instant;
import java.sql.Timestamp;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.web.util.UriComponentsBuilder;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Committed PostgreSQL fixtures in a class-owned disposable schema; no provider ports run. */
class McpProposalApprovalIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    @AutoClose private final NativeBrowserFixture browserFixture = new NativeBrowserFixture();
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    static final String CLIENT = "approval-fixture-client";
    static final String ISSUER = "https://core.example.test/api/v1";
    private static Path keyFile;
    @Autowired McpToolAdapter adapter;
    @Autowired McpGrantRepository grantRepository;
    @Autowired McpGrantAccessService grantAccess;
    @MockitoBean McpAccessProperties accessProperties;
    @Autowired PlatformTransactionManager transactions;
    @Autowired RegisteredClientRepository clients;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        keyFile = Files.createTempFile("mcp-approval-test-", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.approvals.human.enabled", () -> true);
        properties.add("app.approvals.human.origin", () -> "https://core.example.test");
        properties.add("app.mcp.proposals.write-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> ISSUER + "/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", () -> ISSUER);
        properties.add("app.mcp.oauth.resource", () -> ISSUER + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", keyFile::toString);
        properties.add("app.mcp.oauth.key-id", () -> "approval-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT);
        properties.add("app.mcp.oauth.clients[0].name", () -> "Approval fixture client");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
        properties.add("app.mcp.oauth.clients[0].scopes[1]", () -> "mcp.propose");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); if (keyFile != null) Files.deleteIfExists(keyFile);
    }
    UUID grant;
    UUID cattle;
    @BeforeEach void proposalFixtures() throws Exception {
        when(accessProperties.allowedFarms()).thenReturn(Set.of(actor.farm()));
        when(accessProperties.grantTtl()).thenReturn(Duration.ofDays(1));
        grant = UUID.randomUUID();
        insertValidGrant(grant, actor.farm(), CLIENT, Duration.ofDays(1));
        cattle = UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "APPROVAL-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                        "source", "Fixture", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
    }
    private void insertValidGrant(UUID id, UUID farmId, String clientId, Duration ttl) {
        // Consent uses the application clock. DB/JVM clock skew must not invalidate a valid-grant fixture.
        Instant now = Instant.now();
        grantRepository.insert(new Grant(id, actor.user(), farmId, clientId, Set.of("mcp.read", "mcp.propose"),
                0, now.minusSeconds(1), now.plus(ttl), null));
    }
    private JsonNode tool(String name, Map<String, Object> arguments, boolean error) {
        return tool(new VerifiedToken(grant, actor.user(), CLIENT, Set.of("mcp.read", "mcp.propose"), 0), name, arguments, error);
    }
    private JsonNode tool(VerifiedToken binding, String name, Map<String, Object> arguments, boolean error) {
        var context = McpTransportContext.create(Map.of(McpToolAdapter.BINDING,
                binding,
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
        var specification = adapter.specifications(new JacksonMcpJsonMapper(json)).stream()
                .filter(spec -> spec.tool().name().equals(name)).findFirst().orElse(null);
        assertThat(specification).as("implemented proposal/status tool %s", name).isNotNull();
        var result = specification.callHandler().apply(context, toolRequest(name, arguments));
        assertThat(Boolean.TRUE.equals(result.isError())).as("tool error: %s", result.structuredContent()).isEqualTo(error);
        return json.valueToTree(result.structuredContent());
    }
    private Map<String, Object> care(String content) {
        return Map.of("cattleId", cattle.toString(), "taskContent", content,
                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30);
    }
    private JsonNode propose(UUID key, Map<String, Object> arguments) {
        return tool("care_schedule_propose_create", Map.of("idempotencyKey", key.toString(), "arguments", arguments), false);
    }

    @Test void unavailablePlanKeepsMcpProposalReplayAndStatusButCannotCreateNewProposal() {
        UUID key = UUID.randomUUID();
        var arguments = care("Previously accepted proposal");
        var accepted = propose(key, arguments);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly(); // Restore the test owner's term and default plan after this scenario.
            jdbc.update("DELETE FROM owner_plan_terms WHERE owner_user_id=?", actor.user());
            jdbc.update("UPDATE service_plans SET formula=NULL,formula_revision=0 WHERE is_default");
            assertThat(propose(key, arguments).path("proposalId").asString()).isEqualTo(accepted.path("proposalId").asString());
            tool("proposal_get_status", Map.of("proposalId", accepted.path("proposalId").asString()), false);
            var denied = tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(),
                    "arguments", care("New unpaid proposal")), true);
            assertThat(denied.path("code").asString()).isEqualTo("SUBSCRIPTION_POLICY_UNAVAILABLE");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        });
    }
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(servlet -> {
            servlet.setRemoteAddr(browserFixture.remoteAddress());
            servlet.setServerName("core.example.test"); servlet.setServerPort(443); servlet.setScheme("https"); servlet.setSecure(true); return servlet;
        }));
    }
    record Browser(MockHttpSession session, CsrfToken csrf) { }
    private Browser login() throws Exception {
        var page = perform(get("/mcp/login")).andExpect(status().isOk()).andReturn();
        CsrfToken csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        MockHttpSession session = (MockHttpSession) page.getRequest().getSession();
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        var result = perform(post("/mcp/login").session(session).param(csrf.getParameterName(), csrf.getToken())
                .param("username", username).param("password", "StrongPass!123")).andExpect(status().is3xxRedirection()).andReturn();
        session = (MockHttpSession) result.getRequest().getSession(false);
        var current = perform(get("/mcp/login").session(session)).andExpect(status().isOk()).andReturn();
        return new Browser(session, (CsrfToken) current.getRequest().getAttribute(CsrfToken.class.getName()));
    }
    private void approve(Browser browser, String id) throws Exception {
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isSeeOther());
    }
    @Test void genericHumanLoginReturnsToLegacyMcpPreviewWhenBothFeaturesAreEnabled() throws Exception {
        String id = propose(UUID.randomUUID(), care("Shared browser realm fixture")).path("proposalId").asString();
        var saved = perform(get("/approvals/mcp/{id}", id)).andExpect(status().is3xxRedirection()).andReturn();
        var session = (MockHttpSession) saved.getRequest().getSession();
        var page = perform(get("/approvals/login").session(session)).andExpect(status().isOk()).andReturn();
        CsrfToken csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        var signedIn = perform(post("/approvals/login").session(session).param("_csrf", csrf.getToken())
                .param("username", username).param("password", "StrongPass!123")).andExpect(status().is3xxRedirection()).andReturn();
        assertThat(signedIn.getResponse().getRedirectedUrl()).isEqualTo("/approvals/mcp/" + id);
        session = (MockHttpSession) signedIn.getRequest().getSession(false);
        var preview = perform(get("/approvals/mcp/{id}", id).session(session)).andExpect(status().isOk()).andReturn();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        approve(new Browser(session, (CsrfToken) preview.getRequest().getAttribute(CsrfToken.class.getName())), id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
    }
    @Test void structuredCreationReplaysNormalizedPayloadAndConflictsWithoutAnyBusinessOrInferenceWrites() {
        var key = UUID.randomUUID(); var payload = care("  Inspect cattle  ");
        var first = propose(key, payload);
        var normalized = new LinkedHashMap<>(payload); normalized.put("taskContent", "Inspect cattle");
        var replay = propose(key, normalized);
        assertThat(replay.path("proposalId").asString()).isEqualTo(first.path("proposalId").asString());
        assertThat(first.path("approvalUrl").asString()).isEqualTo(ISSUER + "/approvals/mcp/" + first.path("proposalId").asString());
        assertThat(first.path("executed").asBoolean()).isFalse();
        normalized.put("taskContent", "Different command");
        tool("care_schedule_propose_create", Map.of("idempotencyKey", key.toString(), "arguments", normalized), true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE origin='MCP' AND farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void getIsReadOnlyEscapedAndCsrfPostCreatesExactlyOneResourceAndSuccessAuditEvenAfterLostAck() throws Exception {
        String id = propose(UUID.randomUUID(), care("<script>alert('preview')</script>")).path("proposalId").asString();
        var browser = login();
        var page = perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(page.getContentAsString()).contains("&lt;script&gt;").doesNotContain("<script>");
        assertThat(page.getHeader("Cache-Control")).contains("no-store");
        assertThat(page.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("PENDING");
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())).andExpect(status().isForbidden());
        approve(browser, id); approve(browser, id);
        var result = tool("proposal_get_status", Map.of("proposalId", id), false);
        assertThat(result.path("executed").asBoolean()).isTrue();
        assertThat(result.at("/result/resourceId").asString()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isEqualTo(1);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void locatorRequiresOriginalHumanSessionAndLoginReturnsOnlyToItsSafeInternalPath() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        perform(get("/approvals/mcp/{id}", id).header("Authorization", actor.bearer())).andExpect(status().is3xxRedirection());
        var response = perform(get("/approvals/mcp/{id}", id)).andExpect(status().is3xxRedirection()).andReturn();
        var session = (MockHttpSession) response.getRequest().getSession();
        var page = perform(get("/mcp/login").session(session)).andReturn();
        var csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        var logged = perform(post("/mcp/login").session(session).param(csrf.getParameterName(), csrf.getToken())
                .param("username", jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user()))
                .param("password", "StrongPass!123")).andExpect(status().is3xxRedirection()).andReturn();
        assertThat(logged.getResponse().getHeader("Location")).isEqualTo("/approvals/mcp/" + id);
    }
    @Test void rejectedAndExpiredProposalsNeverExecuteAndOriginalRevokedGrantCannotBeReplaced() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        perform(post("/approvals/mcp/{id}/reject", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isSeeOther());
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        String expired = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        jdbc.update("UPDATE agent_action_proposals SET expires_at=now()-interval '1 second' WHERE id=?::uuid", expired);
        perform(post("/approvals/mcp/{id}/approve", expired).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isGone());
        String revoked = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
        perform(get("/approvals/mcp/{id}", revoked).session(browser.session())).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
    private UUID barn() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", id, actor.farm(), "Fixture barn");
        return id;
    }
    private UUID feed() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) VALUES (?,?,?,'kg',1,1,'ACTIVE')",
                id, actor.farm(), "Fixture feed");
        return id;
    }
    @Test void changingTheFeedUnitAfterPreviewRequiresANewProposal() throws Exception {
        UUID barn = barn(), feed = feed();
        String day = LocalDateTime.now().plusDays(2).toLocalDate().toString();
        String id = tool("feeding_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(),
                "arguments", Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2.5,
                        "scheduledTime", "08:00", "startDate", day, "endDate", day, "frequency", "ONCE", "durationMinutes", 30)),
                false).path("proposalId").asString();
        var browser = login();
        String preview = perform(get("/approvals/mcp/{id}", id).session(browser.session()).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(preview).contains("2.5 kg");
        call(as(patch("/feed-types/{id}", feed), actor).header("Idempotency-Key", UUID.randomUUID().toString()),
                Map.of("unit", "bag", "referencePrice", 1), 200);

        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id))
                .isEqualTo("PENDING");
        String stale = perform(get("/approvals/mcp/{id}", id).session(browser.session()).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(stale).contains("2.5 kg", "This proposal cannot be approved", "/reject\" method=")
                .doesNotContain("2.5 bag", "/approve\" method=");
    }

    @Test void approvalSummaryIdentifiesTheFarmFromTheBoundProposal() throws Exception {
        jdbc.update("UPDATE farms SET name=? WHERE id=?", "Fixture East <Farm>", actor.farm());
        UUID foreignFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", foreignFarm, "Fixture West Farm");
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        String page = perform(get("/approvals/mcp/{id}", id).session(login().session())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(outsideTechnicalDetails(page)).contains("Fixture East &lt;Farm&gt;")
                .doesNotContain("Fixture West Farm", actor.farm().toString());
    }

    private static String outsideTechnicalDetails(String page) {
        // The disclosure may carry styling attributes; assert on everything outside it.
        var details = Pattern.compile("<details(?=[\\s>])[^>]*>.*?</details\\s*>", Pattern.DOTALL).matcher(page);
        assertThat(details.find()).as("technical details disclosure is present").isTrue();
        return page.substring(0, details.start()) + page.substring(details.end());
    }

    @Test void approvalAllowsTheRenderedStyleWithoutAllowingArbitraryInlineStyles() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        var page = perform(get("/approvals/mcp/{id}", id).session(login().session())).andExpect(status().isOk())
                .andReturn().getResponse();
        String body = page.getContentAsString(StandardCharsets.UTF_8);
        var style = Pattern.compile("<style>(.*?)</style>", Pattern.DOTALL).matcher(body);
        assertThat(style.find()).isTrue();
        // HTML parsing normalizes newlines before CSP hashes the inline style text.
        String parsedStyle = style.group(1).replace("\r\n", "\n").replace('\r', '\n');
        String hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(parsedStyle.getBytes(StandardCharsets.UTF_8)));

        assertThat(page.getHeaders("Content-Security-Policy")).hasSize(1);
        assertThat(page.getHeader("Content-Security-Policy")).contains("style-src 'sha256-" + hash + "'", "form-action 'self'")
                .doesNotContain("'unsafe-inline'");
        assertThat(body).doesNotContain(" style=");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "SMARTCATTLE_MCP_BROWSER_SMOKE", matches = "1")
    void chromeRendersTheBoundFarmAndKeyboardFocusFromTheApprovalResponse() throws Exception {
        jdbc.update("UPDATE farms SET name=? WHERE id=?", "Fixture CSS Farm", actor.farm());
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        var page = perform(get("/approvals/mcp/{id}", id).session(login().session()).header("Accept-Language", "vi"))
                .andExpect(status().isOk()).andReturn().getResponse();
        Path script = Path.of("..", "..", "tools", "mcp", "approval_browser_smoke.py").toAbsolutePath().normalize();
        Path browserLog = Path.of("target", "mcp-approval-browser.log");
        var chrome = new ProcessBuilder("python", "-u", script.toString()).redirectErrorStream(true)
                .redirectOutput(browserLog.toFile()).start();
        try {
            try (var fixture = chrome.getOutputStream()) {
                fixture.write(json.writeValueAsBytes(Map.of("html", page.getContentAsString(StandardCharsets.UTF_8),
                        "csp", page.getHeader("Content-Security-Policy"),
                        "screenshot", Path.of("target", "mcp-approval-browser.png").toString())));
            }
            boolean completed = chrome.waitFor(45, TimeUnit.SECONDS);
            String output = Files.readString(browserLog, StandardCharsets.UTF_8);
            assertThat(completed).as("Chrome approval render completed: %s", output.strip()).isTrue();
            assertThat(chrome.exitValue()).as("Chrome approval render: %s", output.strip()).isZero();
            assertThat(output).contains("applied CSS, mobile width and keyboard focus verified");
        } finally {
            if (chrome.isAlive()) chrome.destroyForcibly();
        }
    }

    @Test void rejectedFeedingPreviewSurvivesRemovalOfItsBarn() throws Exception {
        UUID barn = barn(), feed = feed();
        String day = LocalDateTime.now().plusDays(2).toLocalDate().toString();
        var browser = login();
        String token = nativeToken(browser, "mcp.read mcp.propose");
        var created = rpc(token, "tools/call", Map.of("name", "feeding_schedule_propose_create", "arguments",
                Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments",
                        Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2.5,
                                "scheduledTime", "08:00", "startDate", day, "endDate", day,
                                "frequency", "ONCE", "durationMinutes", 30))));
        String id = created.at("/result/structuredContent/proposalId").asString();
        assertThat(id).isNotBlank();
        perform(post("/approvals/mcp/{id}/reject", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().is3xxRedirection());
        assertThat(jdbc.update("DELETE FROM barns WHERE farm_id=? AND id=?", actor.farm(), barn)).isEqualTo(1);

        String page = perform(get("/approvals/mcp/{id}", id).session(browser.session()).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(outsideTechnicalDetails(page))
                .contains("Name not verified; see technical details", "Fixture feed", "2.5 kg")
                .doesNotContain(barn.toString(), "Fixture barn");
        assertThat(page).contains(barn.toString()).doesNotContain("/approve\" method=");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
    @Test void allEightStructuredMappingsValidateWithoutEarlyWritesThenUseTheSharedExecutors() throws Exception {
        UUID barn = barn(), feed = feed();
        UUID member = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE user_id=? AND farm_id=?", UUID.class, actor.user(), actor.farm());
        jdbc.update("UPDATE farm_memberships SET farm_display_name=? WHERE farm_id=? AND id=?",
                "Fixture <Owner>", actor.farm(), member);
        var future = LocalDateTime.now().plusDays(2).withNano(0); var past = LocalDateTime.now().minusMinutes(1).withNano(0);
        var payloads = new LinkedHashMap<String, Map<String, Object>>();
        payloads.put("work_task", Map.of("title", "Inspect", "scheduledAt", future.toString(), "busyUntil", future.plusHours(1).toString(),
                "dueAt", future.plusHours(2).toString(), "priority", "NORMAL", "assignedMembershipId", member.toString()));
        payloads.put("feeding_schedule", Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2.5,
                "scheduledTime", "08:00:00", "startDate", future.toLocalDate().toString(), "endDate", future.toLocalDate().toString(), "frequency", "ONCE", "durationMinutes", 30));
        payloads.put("vaccination_schedule", Map.of("targetScope", "CATTLE", "cattleIds", List.of(cattle.toString()), "vaccineName", "Fixture vaccine",
                "preventedDisease", "Fixture disease", "plannedDosage", "1 ml", "scheduledDate", future.toLocalDate().toString(), "scheduledTime", "09:00:00", "durationMinutes", 30));
        payloads.put("care_schedule", care("Inspect"));
        payloads.put("sale_plan", Map.of("name", "Fixture plan", "expectedSaleDate", future.toLocalDate().toString(),
                "items", List.of(Map.of("cattleId", cattle.toString(), "preparationStatus", "PLANNED"))));
        payloads.put("care_record", Map.of("cattleId", cattle.toString(), "performedAt", past.toString(), "content", "Inspect", "result", "Normal"));
        payloads.put("feeding_log", Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "actualQuantity", 2, "fedAt", past.toString()));
        payloads.put("vaccination_record", Map.of("cattleId", cattle.toString(), "vaccineName", "Fixture vaccine", "dosage", "1 ml", "vaccinatedAt", past.toString()));
        var proposalIds = new LinkedHashMap<String, String>();
        Map<String, String> tables = Map.of("work_task", "work_tasks", "feeding_schedule", "feeding_schedules", "vaccination_schedule", "vaccination_schedules",
                "care_schedule", "care_schedules", "sale_plan", "sale_plans", "care_record", "care_records", "feeding_log", "daily_feed_logs", "vaccination_record", "vaccination_records");
        for (var entry : payloads.entrySet()) {
            var result = tool(entry.getKey() + "_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", entry.getValue()), false);
            assertThat(result.path("toolName").asString()).isEqualTo(entry.getKey() + ".create");
            proposalIds.put(entry.getKey(), result.path("proposalId").asString());
        }
        for (String table : tables.values()) assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, actor.farm())).as(table).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_time_plans WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key LIKE 'agent-proposal:%'", Long.class, actor.farm())).isZero();
        var browser = login();
        var readToken = nativeToken(browser, "mcp.read");
        String workPreview = perform(get("/approvals/mcp/{id}", proposalIds.get("work_task")).session(browser.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(outsideTechnicalDetails(workPreview))
                .contains("Fixture &lt;Owner&gt;").doesNotContain("Fixture <Owner>", member.toString());
        Map<String, String> readPrefixes = Map.of("work_task", "work", "feeding_schedule", "feeding_schedule",
                "vaccination_schedule", "vaccination_schedule", "care_schedule", "care_schedule",
                "care_record", "care_record", "feeding_log", "feeding_log", "vaccination_record", "vaccination_record");
        for (var entry : proposalIds.entrySet()) {
            approve(browser, entry.getValue());
            var completed = tool("proposal_get_status", Map.of("proposalId", entry.getValue()), false);
            assertThat(completed.path("executed").asBoolean()).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + tables.get(entry.getKey()) + " WHERE farm_id=?", Long.class, actor.farm())).as(entry.getKey()).isEqualTo(1);
            var prefix = readPrefixes.get(entry.getKey());
            if (prefix == null) continue;
            var item = listedItem(readToken, prefix + "_list", completed.at("/result/resourceId").asString());
            if ("care_schedule".equals(prefix) || "feeding_schedule".equals(prefix)) {
                assertThat(item.path("sourceKind").asString()).isEqualTo(prefix.toUpperCase(Locale.ROOT));
            }
            var detail = mcpRead(readToken, prefix + "_get", Map.of("resourceId", item.path("id").asString()));
            assertThat(detail.path("id")).as(prefix).isEqualTo(item.path("id"));
            switch (prefix) {
                case "work" -> assertThat(detail.path("title").asString()).isEqualTo("Inspect");
                case "feeding_schedule", "care_schedule", "vaccination_schedule" ->
                        assertThat(detail.path("durationMinutes").asInt()).as(prefix).isEqualTo(30);
                case "care_record" -> assertThat(detail.path("content").asString()).isEqualTo("Inspect");
                case "feeding_log" -> assertThat(detail.path("quantity").decimalValue()).isEqualByComparingTo("2");
                case "vaccination_record" -> assertThat(detail.path("vaccineName").asString()).isEqualTo("Fixture vaccine");
                default -> throw new AssertionError(prefix);
            }
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    @Test void listedBatchAndTrackedStockIdsResolveToDetailsLedgerAndFatteningReports() throws Exception {
        UUID lot = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO production_batches(id,farm_id,name,start_date,status)
                VALUES (?,?,'MCP round-trip batch',DATE '2026-01-01','ACTIVE')
                """, lot, actor.farm());
        String batchId = lot.toString();
        var animal = createReadFixture("/cattle", Map.of(
                "code", "MCP-ROUND-TRIP", "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                "productionBatchId", batchId, "source", "Fixture", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "Normal"));
        var growthPath = "/cattle/" + animal.path("id").asString() + "/growth-records";
        String from = "2026-01-10T00:00:00", to = "2026-01-20T00:00:00";
        createReadFixture(growthPath, Map.of("measuredAt", from, "weightKg", 200));
        createReadFixture(growthPath, Map.of("measuredAt", to, "weightKg", 230));
        UUID feedId = feed();
        createReadFixture("/daily-feed-logs", Map.of("productionBatchId", batchId, "feedTypeId", feedId,
                "fedAt", "2026-01-12T08:00:00", "actualQuantity", 90));
        createReadFixture("/production-batches/" + batchId + "/feed-completeness-confirmations",
                Map.of("from", from, "to", to, "confirmed", true));
        var stock = createReadFixture("/stock-items/activate",
                Map.of("itemKind", "FEED", "itemId", feedId, "openingBalance", 20, "lowStockThreshold", 8));

        var token = nativeToken(login(), "mcp.read");
        var listedBatch = listedItem(token, "production_batch_list", batchId);
        var batchArguments = Map.<String, Object>of("resourceId", listedBatch.path("id").asString());
        var detail = mcpRead(token, "production_batch_get", batchArguments);
        assertThat(detail.path("id")).isEqualTo(listedBatch.path("id"));
        assertThat(detail.path("name").asString()).isEqualTo("MCP round-trip batch");
        var reportArguments = Map.<String, Object>of(
                "resourceId", listedBatch.path("id").asString(), "from", from, "to", to);
        var denied = rpc(token, "tools/call", Map.of("name", "fcr_summary", "arguments", reportArguments));
        assertThat(denied.at("/result/isError").asBoolean()).isTrue();
        assertThat(denied.at("/result/structuredContent/code").asString()).isEqualTo("FEATURE_NOT_INCLUDED");
        assertThat(jdbc.update("""
                UPDATE owner_plan_terms SET policy_snapshot=jsonb_set(policy_snapshot, '{capabilities}',
                    (policy_snapshot->'capabilities') || '["FCR_REPORT","LOT_PROFIT"]'::jsonb)
                WHERE owner_user_id=? AND price_vnd=0 AND converted_at IS NULL
                """, actor.user())).isOne();
        var fcr = mcpRead(token, "fcr_summary", reportArguments);
        assertThat(fcr.path("fcr").isNumber()).isTrue();
        assertThat(fcr.path("fcr").decimalValue()).isEqualByComparingTo("3");
        assertThat(fcr.path("totalFeedKg").decimalValue()).isEqualByComparingTo("90");
        assertThat(fcr.path("totalGainKg").decimalValue()).isEqualByComparingTo("30");
        var fattening = mcpRead(token, "fattening_summary", reportArguments);
        assertThat(fattening.at("/herd/windowMemberCount").asInt()).isEqualTo(1);
        assertThat(fattening.at("/fcr/fcr").decimalValue()).isEqualByComparingTo("3");

        var listedStock = listedItem(token, "stock_list", stock.path("id").asString());
        assertThat(listedStock.path("sourceKind").asString()).isEqualTo("TRACKED_STOCK");
        var stockArguments = Map.<String, Object>of("resourceId", listedStock.path("id").asString());
        var stockDetail = mcpRead(token, "stock_get", stockArguments);
        assertThat(stockDetail.path("id")).isEqualTo(listedStock.path("id"));
        assertThat(stockDetail.path("unit").asString()).isEqualTo("kg");
        assertThat(stockDetail.path("onHandQuantity").decimalValue()).isEqualByComparingTo("20");
        var ledger = mcpRead(token, "stock_ledger", stockArguments).path("items");
        assertThat(ledger.size()).isEqualTo(1);
        assertThat(ledger.path(0).path("stockItemId")).isEqualTo(listedStock.path("id"));
        assertThat(ledger.path(0).path("quantityDelta").decimalValue()).isEqualByComparingTo("20");
    }

    private JsonNode createReadFixture(String path, Map<String, Object> body) throws Exception {
        return call(as(post(path), actor).header("Idempotency-Key", UUID.randomUUID()), body, 201).path("data");
    }

    @Test void missingRecordIsNotFoundNotServiceUnavailableForEveryGetTool() throws Exception {
        var token = nativeToken(login(), "mcp.read");
        String missing = java.util.UUID.randomUUID().toString();
        for (String name : java.util.List.of("barn_get", "cattle_get", "production_batch_get", "care_record_get", "care_schedule_get",
                "feeding_log_get", "feeding_schedule_get", "stock_get", "vaccination_record_get", "vaccination_schedule_get", "work_get")) {
            var response = rpc(token, "tools/call", Map.of("name", name, "arguments", Map.of("resourceId", missing)));
            assertThat(response.at("/result/isError").asBoolean()).as(name).isTrue();
            assertThat(response.at("/result/structuredContent/code").asString()).as(name).isEqualTo("RESOURCE_NOT_FOUND");
        }
    }

    private JsonNode mcpRead(String token, String name, Map<String, Object> arguments) throws Exception {
        var response = rpc(token, "tools/call", Map.of("name", name, "arguments", arguments));
        assertThat(response.path("error").isMissingNode()).as(name).isTrue();
        assertThat(response.at("/result/isError").asBoolean()).as(name).isFalse();
        var data = response.at("/result/structuredContent/data");
        assertThat(data.isMissingNode() || data.isNull()).as(name).isFalse();
        return data;
    }

    private JsonNode listedItem(String token, String name, String expectedId) throws Exception {
        assertThat(expectedId).as("Expected persisted ID for %s", name).isNotBlank();
        for (var row : mcpRead(token, name, Map.of()).path("items")) {
            if (expectedId.equals(row.path("id").asString())) return row;
        }
        throw new AssertionError(name + " did not return the persisted fixture ID");
    }
    @Test void simultaneousApprovalsSerializeToOneResourceOneConfirmAndOneSuccess() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        var first = login(); var second = login(); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); approve(first, id); return true; });
            var b = pool.submit(() -> { start.await(); approve(second, id); return true; });
            start.countDown(); assertThat(a.get(15, TimeUnit.SECONDS)).isTrue(); assertThat(b.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        for (String event : List.of("CONFIRM", "EXEC_OK")) assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type=?", Long.class, id, event)).isEqualTo(1);
    }
    @Test void mcpDoesNotRequireAgentCapabilityOrChargeInferenceAndAgentCannotAddressItsRows() throws Exception {
        policy(0, false);
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        call(as(post("/agent/action-proposals/{id}/confirm", id), actor), null, 404);
        approve(login(), id);
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void malformedWrapperCoercedNumbersAndActorFarmTamperingAreRejected() {
        var payload = new LinkedHashMap<>(care("Inspect")); payload.put("farmId", UUID.randomUUID().toString());
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", payload), true);
        payload.remove("farmId"); payload.put("durationMinutes", "30");
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", payload), true);
        tool("care_schedule_propose_create", Map.of("idempotencyKey", "1-1-1-1-1", "arguments", care("Inspect")), true);
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("Inspect"), "actorId", actor.user().toString()), true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE origin='MCP' AND farm_id=?", Long.class, actor.farm())).isZero();
    }
    @Test void creatorOnlyAndCurrentMembershipRoleFarmAccountVersionAndClientScopesAreRequired() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        Actor original = actor; actor = owner();
        perform(get("/approvals/mcp/{id}", id).session(login().session())).andExpect(status().isNotFound()); actor = original;
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", actor.farm());
        perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isForbidden());
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", actor.farm());
        var registered = clients.findByClientId(CLIENT);
        var memory = (InMemoryRegisteredClientRepository) clients;
        memory.save(RegisteredClient.from(registered).scopes(scopes -> scopes.remove("mcp.propose")).build());
        try { perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isForbidden()); }
        finally { memory.save(registered); }
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
        perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
    @Test void workerCanConsentButEveryProposalToolIsOwnerOnly() throws Exception {
        Actor original = actor; Actor account = owner();
        UUID barn = barn(), feed = feed(), workerMembership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                workerMembership, original.farm(), account.user());
        actor = new Actor(account.user(), original.farm(), account.bearer());
        grant = UUID.randomUUID();
        insertValidGrant(grant, actor.farm(), CLIENT, Duration.ofDays(1));
        var browser = login();
        String verifier = "fixture-verifier-0123456789abcdef0123456789abcdef";
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var pending = perform(get("/oauth2/authorize").session(browser.session()).queryParam("response_type", "code").queryParam("client_id", CLIENT)
                .queryParam("redirect_uri", "https://client.example.test/callback").queryParam("scope", "mcp.propose").queryParam("state", "worker-state")
                .queryParam("resource", ISSUER + "/mcp").queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        String state = URLDecoder.decode(UriComponentsBuilder.fromUriString(pending.getHeader("Location")).build().getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        perform(post("/mcp/consent").session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken())
                .param("client_id", CLIENT).param("state", state).param("farmId", actor.farm().toString()).param("decision", "approve"))
                .andExpect(status().isSeeOther());
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("Inspect")), true);
        var future = LocalDateTime.now().plusDays(2).withNano(0);
        var ownerOnly = Map.<String, Map<String, Object>>of(
                "work_task", Map.of("title", "Inspect", "scheduledAt", future.toString(), "busyUntil", future.plusHours(1).toString(), "dueAt", future.plusHours(1).toString(),
                        "priority", "NORMAL", "assignedMembershipId", workerMembership.toString()),
                "feeding_schedule", Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2,
                        "scheduledTime", "08:00:00", "startDate", future.toLocalDate().toString(), "endDate", future.toLocalDate().toString(), "frequency", "ONCE", "durationMinutes", 30),
                "vaccination_schedule", Map.of("targetScope", "CATTLE", "cattleIds", List.of(cattle.toString()), "vaccineName", "Fixture vaccine", "preventedDisease", "Fixture disease",
                        "plannedDosage", "1 ml", "scheduledDate", future.toLocalDate().toString(), "scheduledTime", "09:00:00", "durationMinutes", 30),
                "sale_plan", Map.of("name", "Fixture sale", "expectedSaleDate", future.toLocalDate().toString(), "items", List.of(Map.of("cattleId", cattle.toString(), "preparationStatus", "PLANNED"))),
                // Field workers report through owner-reviewed workflows, never through direct record writes.
                "care_record", Map.of("cattleId", cattle.toString(), "performedAt", future.minusDays(3).toString(), "content", "Inspect", "result", "Normal"),
                "feeding_log", Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "actualQuantity", 2, "fedAt", future.minusDays(3).toString()),
                "vaccination_record", Map.of("cattleId", cattle.toString(), "vaccineName", "Fixture vaccine", "dosage", "1 ml", "vaccinatedAt", future.minusDays(3).toString()),
                "growth_record", Map.of("cattleId", cattle.toString(), "measuredAt", future.minusDays(3).toString(), "weightKg", 250));
        for (var entry : ownerOnly.entrySet()) {
            var denied = tool(entry.getKey() + "_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", entry.getValue()), true);
            assertThat(denied.path("code").asString()).isEqualTo("FORBIDDEN");
        }
        var transport = McpTransportContext.create(Map.of(McpToolAdapter.BINDING, new VerifiedToken(grant, actor.user(), CLIENT, Set.of("mcp.propose"), 0),
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
        assertThat(adapter.visible(transport)).containsExactlyInAnyOrder("proposal_get_status");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_feed_logs WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
    @Test void simultaneousStructuredRetriesReturnOneImmutableProposalWithoutDomainWrites() throws Exception {
        UUID key = UUID.randomUUID(); var payload = care("Inspect"); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return propose(key, payload).path("proposalId").asString(); });
            var b = pool.submit(() -> { start.await(); return propose(key, payload).path("proposalId").asString(); });
            start.countDown(); assertThat(a.get(15, TimeUnit.SECONDS)).isEqualTo(b.get(15, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE origin='MCP' AND farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
    @Test void originalRevocationCannotBeRevivedByReauthorizationAndStatusIsClientUserFarmBound() {
        UUID key = UUID.randomUUID(); var payload = care("Inspect");
        String id = propose(key, payload).path("proposalId").asString(); UUID original = grant;
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", original);
        grant = UUID.randomUUID();
        insertValidGrant(grant, actor.farm(), CLIENT, Duration.ofDays(1));
        tool("care_schedule_propose_create", Map.of("idempotencyKey", key.toString(), "arguments", payload), true);
        tool("proposal_get_status", Map.of("proposalId", id), true);
        assertThat(jdbc.queryForObject("SELECT mcp_grant_id FROM agent_action_proposals WHERE id=?::uuid", UUID.class, id)).isEqualTo(original);
        id = propose(UUID.randomUUID(), payload).path("proposalId").asString(); // A genuinely new proposal, not a revived original grant.
        String otherClient = "other-approval-fixture-client";
        var registered = RegisteredClient.from(clients.findByClientId(CLIENT)).id(UUID.randomUUID().toString()).clientId(otherClient).build();
        ((InMemoryRegisteredClientRepository) clients).save(registered);
        UUID otherGrant = UUID.randomUUID();
        insertValidGrant(otherGrant, actor.farm(), otherClient, Duration.ofDays(1));
        tool(new VerifiedToken(otherGrant, actor.user(), otherClient, Set.of("mcp.read", "mcp.propose"), 0), "proposal_get_status", Map.of("proposalId", id), true);
        tool(new VerifiedToken(grant, UUID.randomUUID(), CLIENT, Set.of("mcp.read", "mcp.propose"), 0), "proposal_get_status", Map.of("proposalId", id), true);
        tool("proposal_get_status", Map.of("proposalId", id, "farmId", UUID.randomUUID().toString()), true);
    }
    @Test void expiryIsCappedByTenMinutesAndOriginalGrantAndReloadNeverExtendsIt() throws Exception {
        grant = UUID.randomUUID();
        insertValidGrant(grant, actor.farm(), CLIENT, Duration.ofMinutes(1));
        var proposal = propose(UUID.randomUUID(), care("Inspect")); String id = proposal.path("proposalId").asString();
        Instant expiry = Instant.parse(proposal.path("expiresAt").asString());
        Instant grantExpiry = jdbc.queryForObject("SELECT expires_at FROM mcp_grants WHERE id=?", Timestamp.class, grant).toInstant();
        assertThat(expiry).isEqualTo(grantExpiry).isBefore(Instant.now().plusSeconds(600));
        var browser = login(); perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isOk());
        assertThat(Instant.parse(tool("proposal_get_status", Map.of("proposalId", id), false).path("expiresAt").asString())).isEqualTo(expiry);
    }
    private void installCareTrigger(String body) {
        jdbc.execute("CREATE FUNCTION phase4_care_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.farm_id='" + actor.farm()
                + "'::uuid THEN " + body + " END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER phase4_care_gate BEFORE INSERT ON care_schedules FOR EACH ROW EXECUTE FUNCTION phase4_care_gate()");
    }
    private void removeCareTrigger() {
        jdbc.execute("DROP TRIGGER phase4_care_gate ON care_schedules"); jdbc.execute("DROP FUNCTION phase4_care_gate()");
    }
    @Test void failedExecutionRetainsConfirmedStateAndSafeRetryCreatesOneResourceAndAudit() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        installCareTrigger("RAISE EXCEPTION 'owned fixture execution failure';");
        try {
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                    .andExpect(status().is5xxServerError());
        } finally { removeCareTrigger(); }
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("CONFIRMED_PENDING_EXECUTION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_FAIL'", Long.class, id)).isEqualTo(1);
        approve(browser, id); approve(browser, id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isEqualTo(1);
    }
    @Test void commitFenceRollsBackResourceWhenOriginalAccountVersionChangesInsideTheTransaction() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        installCareTrigger("UPDATE users SET token_version=token_version+1 WHERE id='" + actor.user() + "'::uuid;");
        try {
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                    .andExpect(status().isForbidden());
        } finally { removeCareTrigger(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("NOT_EXECUTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isZero();
        approve(browser, id);
    }
    @Test void expiryDuringExecutionRollsBackTheResourceAndRecordsExactlyOneExecutionExpiry() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        jdbc.update("UPDATE agent_action_proposals SET expires_at=clock_timestamp()+interval '1 second' WHERE id=?::uuid", id);
        installCareTrigger("PERFORM pg_sleep(1.2);");
        try {
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                    .andExpect(status().isGone());
        } finally { removeCareTrigger(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_EXPIRE'", Long.class, id)).isEqualTo(1);
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                .andExpect(status().isGone());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_EXPIRE'", Long.class, id)).isEqualTo(1);
    }
    @Test void completedWriteWorkflowPublishesOnlyEightProposalsAndScopedStatusNeverExecution() {
        var names = adapter.specifications(new JacksonMcpJsonMapper(json)).stream().map(spec -> spec.tool().name()).toList();
        assertThat(names).hasSize(45).contains("proposal_get_status", "care_schedule_propose_create",
                "work_task_propose_create", "feeding_schedule_propose_create", "vaccination_schedule_propose_create",
                "sale_plan_propose_create", "care_record_propose_create", "feeding_log_propose_create", "vaccination_record_propose_create")
                .noneMatch(name -> name.contains("confirm") || name.contains("execute") || name.contains("approve"));
        assertThat(names.stream().filter(name -> name.endsWith("_propose_create")).toList())
                .containsExactlyInAnyOrder("work_task_propose_create", "feeding_schedule_propose_create",
                        "vaccination_schedule_propose_create", "care_schedule_propose_create", "sale_plan_propose_create",
                        "care_record_propose_create", "feeding_log_propose_create", "vaccination_record_propose_create",
                        "growth_record_propose_create", "cattle_movement_propose_create");
    }
    private void awaitFarmWait(Future<?> operation) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline && !operation.isDone()) {
            Long waiting = FreshPgActivity.queryForObject(jdbc, """
                    SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                    AND wait_event_type='Lock' AND query LIKE 'SELECT f.id FROM farms f WHERE%'
                    """, Long.class);
            if (waiting > 0) return;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
        }
        throw new AssertionError("Approval did not wait on the farm-first authorization lock");
    }
    @ParameterizedTest @ValueSource(strings = {"account-version", "membership", "role", "grant"})
    void freshSqlRightsAfterFarmWaitRejectStaleJpaAndNeverExecute(String change) throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = new AtomicReference<Future<Integer>>();
            new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, actor.farm());
                result.set(pool.submit(() -> perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                        .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andReturn().getResponse().getStatus()));
                awaitFarmWait(result.get());
                switch (change) {
                    case "account-version" -> jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
                    case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
                    case "role" -> jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
                    case "grant" -> jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
                    default -> throw new AssertionError(change);
                }
            });
            assertThat(result.get().get(15, TimeUnit.SECONDS)).isEqualTo(403);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("PENDING");
    }
    private String nativeToken(Browser browser, String scopes) throws Exception {
        String verifier = "native-approval-verifier-0123456789abcdef0123456789abcdef";
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var pending = perform(get("/oauth2/authorize").session(browser.session()).queryParam("response_type", "code").queryParam("client_id", CLIENT)
                .queryParam("redirect_uri", "https://client.example.test/callback").queryParam("scope", scopes).queryParam("state", "native-approval-state")
                .queryParam("resource", ISSUER + "/mcp").queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        String state = URLDecoder.decode(UriComponentsBuilder.fromUriString(pending.getHeader("Location")).build().getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        var consent = perform(post("/mcp/consent").session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken())
                .param("client_id", CLIENT).param("state", state).param("farmId", actor.farm().toString()).param("decision", "approve"))
                .andExpect(status().isSeeOther()).andReturn().getResponse();
        String code = URLDecoder.decode(UriComponentsBuilder.fromUriString(consent.getHeader("Location")).build().getQueryParams().getFirst("code"), StandardCharsets.UTF_8);
        String response = perform(post("/oauth2/token").contentType("application/x-www-form-urlencoded")
                .param("grant_type", "authorization_code").param("client_id", CLIENT).param("redirect_uri", "https://client.example.test/callback")
                .param("code", code).param("code_verifier", verifier).param("resource", ISSUER + "/mcp"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("access_token").asString();
    }
    private JsonNode rpc(String token, String method, Object parameters) throws Exception {
        String response = perform(post("/mcp").header("Host", "core.example.test").header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", "Bearer " + token).contentType("application/json").accept("application/json", "text/event-stream")
                .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", parameters))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        if (response.startsWith("event:") || response.startsWith("data:")) response = response.lines().filter(line -> line.startsWith("data:"))
                .map(line -> line.substring(5).strip()).collect(Collectors.joining("\n"));
        return json.readTree(response);
    }
    @Test void nativeBearerCanCreateAndPollOnlyAndNeverActsAsTheHumanApprovalCredential() throws Exception {
        perform(get("/.well-known/oauth-protected-resource")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scopes_supported[0]").value("mcp.read"))
                .andExpect(jsonPath("$.scopes_supported[1]").value("mcp.propose"));
        var browser = login(); String token = nativeToken(browser, "mcp.propose");
        var listed = rpc(token, "tools/list", Map.of()); assertThat(listed.at("/result/tools").size()).isEqualTo(11);
        var result = rpc(token, "tools/call", Map.of("name", "care_schedule_propose_create", "arguments",
                Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("Inspect"))));
        assertThat(result.at("/result/isError").asBoolean()).isFalse(); String id = result.at("/result/structuredContent/proposalId").asString();
        assertThat(id).isNotBlank();
        String text = result.at("/result/content/0/text").asString();
        assertThat(text).contains(id, result.at("/result/structuredContent/approvalUrl").asString(), "Waiting for approval", "No record has been saved");
        assertThat(rpc(token, "tools/call", Map.of("name", "proposal_execute", "arguments", Map.of("proposalId", id))).path("error").isMissingNode()).isFalse();
        perform(get("/approvals/mcp/{id}", id).header("Authorization", "Bearer " + token)).andExpect(status().is3xxRedirection());
        perform(post("/approvals/mcp/{id}/approve", id).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        approve(browser, id);
        assertThat(rpc(token, "tools/call", Map.of("name", "proposal_get_status", "arguments", Map.of("proposalId", id)))
                .at("/result/structuredContent/executed").asBoolean()).isTrue();
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void approvedCareScheduleCanBeReadBackWithItsPersistedDuration() throws Exception {
        var browser = login();
        String token = nativeToken(browser, "mcp.read mcp.propose");
        var created = rpc(token, "tools/call", Map.of("name", "care_schedule_propose_create", "arguments",
                Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("MCP duration round trip"))));
        var proposal = created.at("/result/structuredContent");
        assertThat(proposal.path("lifecycleStatus").asString()).isEqualTo("PENDING");
        String id = proposal.path("proposalId").asString();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        String cattleCode = jdbc.queryForObject("SELECT code FROM cattle WHERE farm_id=? AND id=?",
                String.class, actor.farm(), cattle);
        var preview = perform(get("/approvals/mcp/{id}", id).session(browser.session()).header("Accept-Language", "vi"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(preview).contains("Chi tiết kỹ thuật");
        assertThat(outsideTechnicalDetails(preview)).contains("Tạo lịch chăm sóc", cattleCode, "30 phút")
                .doesNotContain(cattle.toString(), "care_schedule.create");

        approve(browser, id);
        var completed = rpc(token, "tools/call", Map.of("name", "proposal_get_status",
                "arguments", Map.of("proposalId", id)));
        assertThat(completed.at("/result/structuredContent/lifecycleStatus").asString()).isEqualTo("EXECUTED");
        String scheduleId = completed.at("/result/structuredContent/result/resourceId").asString();
        assertThat(scheduleId).isNotBlank();
        var schedule = rpc(token, "tools/call", Map.of("name", "care_schedule_get",
                "arguments", Map.of("resourceId", scheduleId)));
        assertThat(schedule.at("/result/structuredContent/data/durationMinutes").asInt()).isEqualTo(30);
        assertThat(schedule.at("/result/structuredContent/data/taskContent").asString()).isEqualTo("MCP duration round trip");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
    }

    @Test void emptyOperatorAllowlistAndReadOnlyGrantCannotCreateOrPollProposals() {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString();
        when(accessProperties.allowedFarms()).thenReturn(Set.of());
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("Inspect")), true);
        tool("proposal_get_status", Map.of("proposalId", id), true);
        when(accessProperties.allowedFarms()).thenReturn(Set.of(actor.farm()));
        tool(new VerifiedToken(grant, actor.user(), CLIENT, Set.of("mcp.read"), 0), "care_schedule_propose_create",
                Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", care("Inspect")), true);
        tool(new VerifiedToken(grant, actor.user(), CLIENT, Set.of("mcp.read"), 0), "proposal_get_status", Map.of("proposalId", id), true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE origin='MCP' AND farm_id=?", Long.class, actor.farm())).isEqualTo(1);
    }
    @Test void foreignFarmResourceAndHumanSuppliedPayloadNeverChangeTheStoredAuthorizedCommand() throws Exception {
        Actor foreign = owner();
        String foreignCattle = call(as(post("/cattle"), foreign).header("Idempotency-Key", UUID.randomUUID()), Map.of(
                "code", "FOREIGN-PHASE4-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                "source", "Fixture", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString();
        var payload = new LinkedHashMap<>(care("Inspect")); payload.put("cattleId", foreignCattle);
        tool("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", payload), true);
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken())
                .param("actorId", UUID.randomUUID().toString()).param("farmId", UUID.randomUUID().toString()).param("taskContent", "Tampered command"))
                .andExpect(status().isSeeOther());
        assertThat(jdbc.queryForObject("SELECT task_content FROM care_schedules WHERE farm_id=?", String.class, actor.farm())).isEqualTo("Inspect");
        assertThat(jdbc.queryForObject("SELECT created_by FROM care_schedules WHERE farm_id=?", UUID.class, actor.farm())).isEqualTo(actor.user());
    }
    @Test void validGrantForAnotherFarmCannotPollAnExistingProposalFromTheOriginalFarm() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); Actor otherFarm = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), otherFarm.farm(), actor.user());
        when(accessProperties.allowedFarms()).thenReturn(Set.of(actor.farm(), otherFarm.farm()));
        UUID foreignGrant = UUID.randomUUID();
        insertValidGrant(foreignGrant, otherFarm.farm(), CLIENT, Duration.ofDays(1));
        var binding = new VerifiedToken(foreignGrant, actor.user(), CLIENT, Set.of("mcp.read", "mcp.propose"), 0);
        assertThat(grantAccess.authorize(binding).context().farmId()).isEqualTo(otherFarm.farm());
        var denied = tool(binding, "proposal_get_status", Map.of("proposalId", id), true);
        assertThat(denied.path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, otherFarm.farm())).isZero();
    }
    @Test void originalGrantRevocationInsideExecutionIsFencedBeforeCommitAndRollsBackAllEffects() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        installCareTrigger("UPDATE mcp_grants SET revoked_at=clock_timestamp() WHERE id='" + grant + "'::uuid;");
        try {
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                    .andExpect(status().isForbidden());
        } finally { removeCareTrigger(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT revoked_at FROM mcp_grants WHERE id=?", Timestamp.class, grant)).isNull();
        approve(browser, id);
    }
    // BEGIN selected SELF-only cattle proposal tests (existing discovery assertions remain unchanged).
    @Test void selfGrowthProposalRequiresHumanApprovalAndPersistsExactWeightOnlyOnce() throws Exception {
        CattleEffects before = cattleEffects();
        var proposed = cattleProposal("growth_record", growthArguments(), false);
        String id = proposed.path("proposalId").asString();
        assertThat(proposed.path("toolName").asString()).isEqualTo("growth_record.create");
        assertThat(proposed.path("executed").asBoolean()).isFalse();
        assertThat(cattleEffects()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT (proposed_changes->>'weightKg')::numeric FROM agent_action_proposals WHERE id=?::uuid",
                BigDecimal.class, id)).isEqualByComparingTo("234.567");

        Browser browser = login();
        String preview = perform(get("/approvals/mcp/{id}", id).session(browser.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).contains("234.567", "measuredAt").doesNotContain("adgKgPerDay");
        assertThat(cattleEffects()).isEqualTo(before);
        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())).andExpect(status().isForbidden());
        assertThat(cattleEffects()).isEqualTo(before);
        approve(browser, id);
        approve(browser, id);

        assertThat(cattleEffects()).isEqualTo(new CattleEffects(before.growth() + 1, before.movements(),
                before.receipts() + 1, before.audit() + 1, before.sync() + 1));
        UUID growth = jdbc.queryForObject("SELECT id FROM growth_records WHERE farm_id=? AND cattle_id=?", UUID.class, actor.farm(), cattle);
        assertThat(jdbc.queryForObject("SELECT weight_kg FROM growth_records WHERE id=?", BigDecimal.class, growth))
                .isEqualByComparingTo("234.567");
        assertThat(jdbc.queryForObject("SELECT created_by FROM growth_records WHERE id=?", UUID.class, growth)).isEqualTo(actor.user());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=? AND action='GROWTH'",
                Long.class, actor.farm(), cattle)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=? AND entity_type='GROWTH_RECORD' AND entity_id=?",
                Long.class, actor.farm(), growth)).isEqualTo(1);
        assertCattleProposalReceipt(id, "/cattle/" + cattle + "/growth-records");
        assertCattleProposalExecutedOnce(id);
    }

    @Test void selfMovementPreviewUsesStoredFromBarnAndApprovalMovesToDestinationOnlyOnce() throws Exception {
        UUID source = cattleBarn("Before"), destination = cattleBarn("After");
        manualCattleMove(source, "2026-02-01T08:00:00");
        CattleEffects before = cattleEffects();
        var proposed = cattleProposal("cattle_movement", movementArguments(destination), false);
        String id = proposed.path("proposalId").asString();
        assertThat(proposed.path("toolName").asString()).isEqualTo("cattle_movement.create");
        assertThat(cattleEffects()).isEqualTo(before);
        JsonNode basis = cattleExecutionBasis(id);
        assertThat(basis.path("fromBarnId").asString()).isEqualTo(source.toString());
        JsonNode payload = json.readTree(jdbc.queryForObject("SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?::uuid", String.class, id));
        assertThat(payload.propertyNames()).doesNotContain("fromBarnId", "execution_basis", "executionBasis", "movementCount");
        Browser browser = login();
        String preview = perform(get("/approvals/mcp/{id}", id).session(browser.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).contains(source.toString(), destination.toString());
        assertThat(cattleEffects()).isEqualTo(before);
        assertThat(currentCattleBarn()).isEqualTo(source);
        approve(browser, id);
        approve(browser, id);

        assertThat(currentCattleBarn()).isEqualTo(destination);
        assertThat(cattleEffects()).isEqualTo(new CattleEffects(before.growth(), before.movements() + 1,
                before.receipts() + 1, before.audit() + 1, before.sync() + 1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=? AND from_barn_id=? AND to_barn_id=?",
                Long.class, actor.farm(), cattle, source, destination)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=? AND entity_type='CATTLE' AND entity_id=? AND payload->>'barnId'=?",
                Long.class, actor.farm(), cattle, destination.toString())).isEqualTo(1);
        assertThat(cattleExecutionBasis(id)).isEqualTo(basis);
        assertCattleProposalReceipt(id, "/cattle/" + cattle + "/movements");
        assertCattleProposalExecutedOnce(id);
    }

    @Test void cattleSelfToolsRejectOwnerModeAndAnyClientSuppliedExecutionBasis() throws Exception {
        UUID destination = cattleBarn("Closed inputs");
        CattleEffects before = cattleEffects();
        for (String name : List.of("growth_record", "cattle_movement")) {
            Map<String, Object> arguments = "growth_record".equals(name) ? growthArguments() : movementArguments(destination);
            tool(name + "_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(),
                    "approvalMode", "OWNER", "arguments", arguments), true);
            for (String field : List.of("execution_basis", "executionBasis", "fromBarnId", "movementCount")) {
                Map<String, Object> injected = new LinkedHashMap<>(arguments);
                injected.put(field, "fromBarnId".equals(field) ? UUID.randomUUID().toString() : Map.of("fromBarnId", UUID.randomUUID().toString()));
                cattleProposal(name, injected, true);
            }
            tool(name + "_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF",
                    "arguments", arguments, "execution_basis", Map.of("fromBarnId", UUID.randomUUID().toString())), true);
        }
        assertThat(cattleEffects()).isEqualTo(before);
        assertNoCattleProposalsStored();
    }

    @Test void growthProposalRejectsScaleCoercionNonfiniteAndInvalidHistoricalTimesWithoutEffects() {
        CattleEffects before = cattleEffects();
        for (Object invalid : List.of(new BigDecimal("234.5678"), new BigDecimal("1000000000"),
                BigDecimal.ZERO, new BigDecimal("-1"), "234.567", Double.NaN, Double.POSITIVE_INFINITY)) {
            Map<String, Object> arguments = new LinkedHashMap<>(growthArguments());
            arguments.put("weightKg", invalid);
            cattleProposal("growth_record", arguments, true);
        }
        for (String time : List.of("2025-12-31T23:59:59", "2026-02-30T08:00:00",
                "2026-02-03T08:00:00Z", "2026-02-03T08:00:00+07:00", "2026-02-03T08:00:00-03:00",
                LocalDateTime.now().plusDays(1).withNano(0).toString())) {
            Map<String, Object> arguments = new LinkedHashMap<>(growthArguments());
            arguments.put("measuredAt", time);
            cattleProposal("growth_record", arguments, true);
        }
        assertThat(cattleEffects()).isEqualTo(before);
        assertNoCattleProposalsStored();
    }

    @Test void movementProposalRejectsFutureIntakeAndLastMovementChronologyWithoutEffects() throws Exception {
        UUID source = cattleBarn("Chronology source"), destination = cattleBarn("Chronology destination");
        manualCattleMove(source, "2026-02-02T08:00:00");
        CattleEffects before = cattleEffects();
        for (String time : List.of("2025-12-31T23:59:59", "2026-02-01T08:00:00",
                "2026-02-03T08:00:00Z", "2026-02-03T08:00:00+07:00", "2026-02-03T08:00:00-03:00",
                LocalDateTime.now().plusDays(1).withNano(0).toString())) {
            Map<String, Object> arguments = new LinkedHashMap<>(movementArguments(destination));
            arguments.put("movedAt", time);
            cattleProposal("cattle_movement", arguments, true);
        }
        assertThat(currentCattleBarn()).isEqualTo(source);
        assertThat(cattleEffects()).isEqualTo(before);
        assertNoCattleProposalsStored();
    }

    @Test void movementRoundTripInvalidatesStoredBasisEvenWhenBarnAndLastTimestampMatch() throws Exception {
        UUID source = cattleBarn("Round trip A"), intermediate = cattleBarn("Round trip B"), destination = cattleBarn("Proposed C");
        String sameTimestamp = "2026-02-01T08:00:00";
        manualCattleMove(source, sameTimestamp);
        String id = cattleProposal("cattle_movement", movementArguments(destination), false).path("proposalId").asString();
        JsonNode basis = cattleExecutionBasis(id);
        Timestamp originalLastMove = jdbc.queryForObject("SELECT max(moved_at) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?",
                Timestamp.class, actor.farm(), cattle);
        Browser browser = login();
        perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isOk());
        // Existing CattleService allows equal timestamps. Two genuine commands still advance history.
        manualCattleMove(intermediate, sameTimestamp);
        manualCattleMove(source, sameTimestamp);
        assertThat(currentCattleBarn()).isEqualTo(source);
        assertThat(jdbc.queryForObject("SELECT max(moved_at) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?",
                Timestamp.class, actor.farm(), cattle)).isEqualTo(originalLastMove);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?",
                Long.class, actor.farm(), cattle)).isEqualTo(3);
        CattleEffects afterManualMoves = cattleEffects();

        perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        assertThat(currentCattleBarn()).isEqualTo(source);
        assertThat(cattleEffects()).isEqualTo(afterManualMoves);
        assertThat(cattleExecutionBasis(id)).isEqualTo(basis);
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("NOT_EXECUTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isZero();
    }

    @Test void movementAndGrowthApprovalsRecheckOwnerRoleAfterDemotion() throws Exception {
        UUID destination = cattleBarn("Role destination");
        String move = cattleProposal("cattle_movement", movementArguments(destination), false).path("proposalId").asString();
        String growth = cattleProposal("growth_record", growthArguments(), false).path("proposalId").asString();
        Browser browser = login();
        CattleEffects before = cattleEffects();
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        perform(get("/approvals/mcp/{id}", move).session(browser.session())).andExpect(status().isForbidden());
        perform(post("/approvals/mcp/{id}/approve", move).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isForbidden());
        assertThat(cattleProposal("cattle_movement", movementArguments(destination), true).path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(cattleEffects()).isEqualTo(before);
        // Growth is owner-only too: once demoted, the same worker can neither open nor approve the pending growth proposal.
        perform(get("/approvals/mcp/{id}", growth).session(browser.session())).andExpect(status().isForbidden());
        perform(post("/approvals/mcp/{id}/approve", growth).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isForbidden());
        assertThat(cattleProposal("growth_record", growthArguments(), true).path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(cattleEffects()).isEqualTo(before);
    }

    @Test void cattleSelfApprovalsRequireOriginalUnrevokedGrantAndNeverWriteOnRevocation() throws Exception {
        UUID destination = cattleBarn("Revoke destination");
        String growth = cattleProposal("growth_record", growthArguments(), false).path("proposalId").asString();
        String move = cattleProposal("cattle_movement", movementArguments(destination), false).path("proposalId").asString();
        Browser browser = login();
        CattleEffects before = cattleEffects();
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
        for (String id : List.of(growth, move)) {
            perform(get("/approvals/mcp/{id}", id).session(browser.session())).andExpect(status().isForbidden());
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isForbidden());
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("NOT_EXECUTED");
        }
        assertThat(cattleEffects()).isEqualTo(before);
    }

    private Map<String, Object> growthArguments() {
        return Map.of("cattleId", cattle.toString(), "measuredAt", "2026-02-03T08:00:00",
                "weightKg", new BigDecimal("234.567"), "note", "Recorded scale measurement");
    }

    private Map<String, Object> movementArguments(UUID destination) {
        return Map.of("cattleId", cattle.toString(), "toBarnId", destination.toString(),
                "movedAt", "2026-02-03T08:00:00", "reason", "Recorded barn reassignment");
    }

    private JsonNode cattleProposal(String name, Map<String, Object> arguments, boolean error) {
        // Existing tool helper asserts the real catalog registration first: absent names are a meaningful RED.
        return tool(name + "_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(),
                "approvalMode", "SELF", "arguments", arguments), error);
    }

    private UUID cattleBarn(String label) throws Exception {
        return UUID.fromString(call(as(post("/barns"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("name", label + " " + UUID.randomUUID(), "capacity", 30), 201).at("/data/id").asString());
    }

    private void manualCattleMove(UUID destination, String time) throws Exception {
        call(as(post("/cattle/{id}/movements", cattle), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toBarnId", destination, "movedAt", time, "reason", "Manual fixture movement"), 201);
    }

    private UUID currentCattleBarn() {
        return jdbc.queryForObject("SELECT barn_id FROM cattle WHERE farm_id=? AND id=?", UUID.class, actor.farm(), cattle);
    }

    private JsonNode cattleExecutionBasis(String id) {
        return json.readTree(jdbc.queryForObject("SELECT execution_basis::text FROM agent_action_proposals WHERE id=?::uuid", String.class, id));
    }

    private record CattleEffects(long growth, long movements, long receipts, long audit, long sync) { }

    private CattleEffects cattleEffects() {
        return new CattleEffects(
                jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), cattle),
                jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), cattle),
                jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, actor.farm()),
                jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), cattle),
                jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm()));
    }

    private void assertCattleProposalReceipt(String id, String route) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key=? AND route=?",
                Long.class, actor.farm(), "agent-proposal:" + id, route)).isEqualTo(1);
    }

    private void assertCattleProposalExecutedOnce(String id) {
        assertThat(tool("proposal_get_status", Map.of("proposalId", id), false).path("executed").asBoolean()).isTrue();
        for (String event : List.of("CONFIRM", "EXEC_OK")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type=?",
                    Long.class, id, event)).isEqualTo(1);
        }
        assertThat(counter("used")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }

    private void assertNoCattleProposalsStored() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND origin='MCP'",
                Long.class, actor.farm())).isZero();
    }
    // END selected SELF-only cattle proposal tests.

    @ParameterizedTest @ValueSource(strings = {"growth_record", "cattle_movement"})
    void concurrentCattleApprovalPostsCreateOneDomainReceiptAuditAndSyncChange(String toolName) throws Exception {
        UUID destination = cattleBarn("Concurrent destination");
        String id = cattleProposal(toolName, toolName.equals("growth_record") ? growthArguments() : movementArguments(destination), false)
                .path("proposalId").asString();
        Browser browser = login(); CattleEffects before = cattleEffects();
        CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 2; i++) requests.add(pool.submit(() -> {
                ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                return perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                        .param(browser.csrf().getParameterName(), browser.csrf().getToken()))
                        .andReturn().getResponse().getStatus();
            }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            for (var request : requests) assertThat(request.get(15, TimeUnit.SECONDS)).isEqualTo(303);
        }
        boolean growth = toolName.equals("growth_record");
        assertThat(cattleEffects()).isEqualTo(new CattleEffects(before.growth() + (growth ? 1 : 0),
                before.movements() + (growth ? 0 : 1), before.receipts() + 1, before.audit() + 1, before.sync() + 1));
        assertCattleProposalExecutedOnce(id);
    }

    @ParameterizedTest @ValueSource(strings = {"growth_record", "cattle_movement"})
    void failedCattleAuditRollsBackDomainReceiptSyncAndSuccessThenCanRetry(String toolName) throws Exception {
        UUID destination = cattleBarn("Rollback destination");
        String id = cattleProposal(toolName, toolName.equals("growth_record") ? growthArguments() : movementArguments(destination), false)
                .path("proposalId").asString();
        JsonNode basis = cattleExecutionBasis(id);
        Browser browser = login(); CattleEffects before = cattleEffects();
        jdbc.execute("CREATE FUNCTION cattle_proposal_audit_failure_fixture() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Fixture audit failure' USING ERRCODE='23514'; END $$");
        jdbc.execute("CREATE TRIGGER cattle_proposal_audit_failure_fixture BEFORE INSERT ON cattle_audit_logs FOR EACH ROW WHEN (NEW.farm_id='" + actor.farm() + "'::uuid) EXECUTE FUNCTION cattle_proposal_audit_failure_fixture()");
        try {
            perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        } finally {
            jdbc.execute("DROP TRIGGER cattle_proposal_audit_failure_fixture ON cattle_audit_logs");
            jdbc.execute("DROP FUNCTION cattle_proposal_audit_failure_fixture()");
        }
        assertThat(cattleEffects()).isEqualTo(before);
        assertThat(cattleExecutionBasis(id)).isEqualTo(basis);
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("NOT_EXECUTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isZero();
        approve(browser, id);
        boolean growth = toolName.equals("growth_record");
        assertThat(cattleEffects()).isEqualTo(new CattleEffects(before.growth() + (growth ? 1 : 0),
                before.movements() + (growth ? 0 : 1), before.receipts() + 1, before.audit() + 1, before.sync() + 1));
        assertCattleProposalExecutedOnce(id);
    }

    @Test void movementRechecksDestinationStateAndCattleStatusAfterPreviewBeforeMutation() throws Exception {
        UUID destination = cattleBarn("Destination becomes inactive");
        String move = cattleProposal("cattle_movement", movementArguments(destination), false).path("proposalId").asString();
        String growth = cattleProposal("growth_record", growthArguments(), false).path("proposalId").asString();
        Browser browser = login(); CattleEffects before = cattleEffects();
        jdbc.update("UPDATE barns SET status='INACTIVE' WHERE farm_id=? AND id=?", actor.farm(), destination);
        perform(post("/approvals/mcp/{id}/approve", move).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        jdbc.update("UPDATE cattle SET status='EXITED' WHERE farm_id=? AND id=?", actor.farm(), cattle);
        perform(post("/approvals/mcp/{id}/approve", growth).session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isConflict());
        assertThat(cattleEffects()).isEqualTo(before);
    }

    @Test void twoMovementApprovalsCannotOverfillTheLastDestinationPlace() throws Exception {
        UUID destination = UUID.fromString(call(as(post("/barns"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("name", "One place " + UUID.randomUUID(), "capacity", 1), 201).at("/data/id").asString());
        UUID other = UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "CAPACITY-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                        "source", "Fixture", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
        var first = cattleProposal("cattle_movement", movementArguments(destination), false).path("proposalId").asString();
        var otherArguments = new LinkedHashMap<>(movementArguments(destination)); otherArguments.put("cattleId", other.toString());
        var second = cattleProposal("cattle_movement", otherArguments, false).path("proposalId").asString();
        Browser browser = login();
        long receipts = jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, actor.farm());
        long sync = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm());
        CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var pending = new ArrayList<Future<Integer>>();
            for (String id : List.of(first, second)) pending.add(pool.submit(() -> {
                ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                return perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                        .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andReturn().getResponse().getStatus();
            }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(List.of(pending.get(0).get(15, TimeUnit.SECONDS), pending.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(303, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=? AND barn_id=?", Long.class, actor.farm(), destination)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND action='MOVEMENT'", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(receipts + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(sync + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id IN (?::uuid,?::uuid) AND event_type='EXEC_OK'", Long.class, first, second)).isEqualTo(1);
    }

    @Test void clientProposalScopeRemovedDuringExecutionIsRecheckedAtCommitNotOnlyAtTheInitialPage() throws Exception {
        String id = propose(UUID.randomUUID(), care("Inspect")).path("proposalId").asString(); var browser = login();
        var registered = clients.findByClientId(CLIENT); var memory = (InMemoryRegisteredClientRepository) clients;
        installCareTrigger("PERFORM pg_sleep(2);");
        try (var pool = Executors.newSingleThreadExecutor()) {
            var decision = pool.submit(() -> perform(post("/approvals/mcp/{id}/approve", id).session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andReturn().getResponse().getStatus());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8); boolean executing = false;
            while (System.nanoTime() < deadline && !decision.isDone()) {
                Long sleeping = FreshPgActivity.queryForObject(jdbc, """
                        SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                        AND wait_event='PgSleep' AND lower(query) LIKE 'insert into care_schedules%'
                        """, Long.class);
                if (sleeping > 0) { executing = true; break; }
                Thread.sleep(20);
            }
            assertThat(executing).as("entered real domain executor before changing registered client scope").isTrue();
            memory.save(RegisteredClient.from(registered).scopes(scopes -> scopes.remove("mcp.propose")).build());
            assertThat(decision.get(15, TimeUnit.SECONDS)).isEqualTo(403);
        } finally { memory.save(registered); removeCareTrigger(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isZero();
        approve(browser, id);
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
