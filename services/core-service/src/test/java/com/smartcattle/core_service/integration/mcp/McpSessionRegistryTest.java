package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Authorized;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import io.modelcontextprotocol.spec.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import jakarta.servlet.FilterChain;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpSessionRegistryTest {
    private static final Instant NOW = Instant.parse("2026-10-18T00:00:00Z");
    private final MutableClock clock = new MutableClock();
    private final McpGrantAccessService access = mock(McpGrantAccessService.class);
    private final McpSessionRegistry registry = new McpSessionRegistry(
            new McpSessionProperties(true, 4, 8, Duration.ofSeconds(30), Duration.ofSeconds(30)), access, clock);
    private final UUID user = UUID.randomUUID(), farm = UUID.randomUUID(), grant = UUID.randomUUID();
    private final Context context = new Context(user, farm, "fixture", Set.of("mcp.read"));
    private final HttpIdentity identity = new HttpIdentity(new VerifiedToken(grant, user, "fixture", Set.of("mcp.read"), 0,
            NOW.plusSeconds(60)), context);
    private final AtomicInteger closed = new AtomicInteger();
    private final String id = UUID.randomUUID().toString();
    private final JsonMapper json = JsonMapper.builder().build();

    @AfterEach void cleanup() { registry.close(); }
    private void register(Instant grantExpiry) {
        when(access.authorize(any())).thenReturn(new Authorized(new User(), context, grantExpiry));
        var session = new McpStreamableServerSession(id, ClientCapabilities.builder().build(), Implementation.builder("fixture", "1").build(),
                Duration.ofSeconds(1), Map.of(), Map.of(), () -> Mono.fromRunnable(closed::incrementAndGet));
        registry.register(session, identity);
    }
    private MockHttpServletRequest request(String method) {
        var request = new MockHttpServletRequest(method, "/mcp"); request.addHeader("MCP-Session-Id", id); return request;
    }
    private int call(HttpIdentity caller) throws Exception {
        var response = new MockHttpServletResponse(); registry.filter(request("POST"), response, (req, res) -> { }, caller, json);
        return response.getStatus();
    }
    @Test void absoluteDeadlineDoesNotSlideWithANewerTokenOrMoreRequests() throws Exception {
        register(NOW.plusSeconds(300));
        clock.now = NOW.plusSeconds(29); assertThat(call(identity)).isEqualTo(200);
        var renewed = new HttpIdentity(new VerifiedToken(grant, user, "fixture", Set.of("mcp.read"), 0,
                NOW.plusSeconds(300)), context);
        clock.now = NOW.plusSeconds(30); assertThat(call(renewed)).isEqualTo(404);
        assertThat(closed).hasValue(1);
    }
    @Test void earlierGrantExpiryWinsOverTokenAndConfiguredTtl() throws Exception {
        register(NOW.plusSeconds(12)); clock.now = NOW.plusSeconds(12);
        assertThat(call(identity)).isEqualTo(404); assertThat(closed).hasValue(1);
    }
    @Test void expiredOrMissingTokenDeadlineCannotCreateASession() {
        when(access.authorize(any())).thenReturn(new Authorized(new User(), context, NOW.plusSeconds(300)));
        var session = new McpStreamableServerSession(id, ClientCapabilities.builder().build(), Implementation.builder("fixture", "1").build(),
                Duration.ofSeconds(1), Map.of(), Map.of());
        var absentExpiry = new HttpIdentity(new VerifiedToken(grant, user, "fixture", Set.of("mcp.read"), 0), context);
        assertThatThrownBy(() -> registry.register(session, absentExpiry)).isInstanceOf(AppException.class);
    }
    @ParameterizedTest @ValueSource(strings = {"user", "farm", "client", "grant", "scope", "version"})
    void independentlyAuthorizedIdentityCannotStealSession(String changed) throws Exception {
        register(NOW.plusSeconds(300));
        UUID candidateUser = changed.equals("user") ? UUID.randomUUID() : user;
        UUID candidateFarm = changed.equals("farm") ? UUID.randomUUID() : farm;
        String candidateClient = changed.equals("client") ? "other" : "fixture";
        Set<String> scopes = changed.equals("scope") ? Set.of("mcp.propose") : Set.of("mcp.read");
        var candidate = new HttpIdentity(new VerifiedToken(changed.equals("grant") ? UUID.randomUUID() : grant, candidateUser,
                candidateClient, scopes, changed.equals("version") ? 1 : 0, NOW.plusSeconds(60)),
                new Context(candidateUser, candidateFarm, candidateClient, scopes));
        assertThat(call(candidate)).isEqualTo(404);
        assertThat(call(identity)).isEqualTo(200); assertThat(closed).hasValue(0);
    }
    @Test void revocationSweepClosesAnOtherwiseUnexpiredSession() throws Exception {
        register(NOW.plusSeconds(300));
        when(access.authorize(any())).thenThrow(new AppException(ErrorCode.FORBIDDEN));
        registry.sweep(); assertThat(call(identity)).isEqualTo(404); assertThat(closed).hasValue(1);
    }
    @Test void rejectedFifthRequestMustNotPoisonTheListeningStreamSlot() throws Exception {
        register(NOW.plusSeconds(300));
        occupy(4);
        var called = new AtomicBoolean(); var response = new MockHttpServletResponse();
        registry.filter(request("GET"), response, (req, res) -> called.set(true), identity, json);
        assertThat(response.getStatus()).isEqualTo(200); assertThat(called).isTrue();
    }
    @Test void idleExpiryAndShutdownCloseSessionsAndDoNotAdmitNewWork() throws Exception {
        register(NOW.plusSeconds(300));
        clock.now = NOW.plusSeconds(30); registry.sweep();
        assertThat(call(identity)).isEqualTo(404); assertThat(closed).hasValue(1);
        clock.now = NOW; register(NOW.plusSeconds(300)); registry.close();
        assertThat(closed).hasValue(2);
        assertThatThrownBy(() -> register(NOW.plusSeconds(300))).isInstanceOf(AppException.class);
        var denied = new MockHttpServletResponse();
        registry.filter(new MockHttpServletRequest("POST", "/mcp"), denied,
                (request, response) -> { throw new AssertionError("closed registry"); }, identity, json);
        assertThat(denied.getStatus()).isEqualTo(503);
    }
    @Test void completionOfAListeningStreamInvalidatesSessionAndReleasesItsPermits() throws Exception {
        register(NOW.plusSeconds(300));
        var request = request("GET"); request.setAsyncSupported(true);
        registry.filter(request, new MockHttpServletResponse(), (req, res) -> req.startAsync(), identity, json);
        var duplicate = new MockHttpServletResponse();
        registry.filter(request("GET"), duplicate, (req, res) -> { throw new AssertionError("second listener"); }, identity, json);
        assertThat(duplicate.getStatus()).isEqualTo(503);
        request.getAsyncContext().complete();
        assertThat(call(identity)).isEqualTo(404); assertThat(closed).hasValue(1);
        register(NOW.plusSeconds(300)); assertThat(call(identity)).isEqualTo(200);
    }
    @Test void anOpenStreamStillClosesAtTheAbsoluteDeadline() throws Exception {
        register(NOW.plusSeconds(300));
        var request = request("GET"); request.setAsyncSupported(true);
        registry.filter(request, new MockHttpServletResponse(), (req, res) -> req.startAsync(), identity, json);
        clock.now = NOW.plusSeconds(30); registry.sweep();
        assertThat(call(identity)).isEqualTo(404); assertThat(closed).hasValue(1);
        request.getAsyncContext().complete();
    }
    private void occupy(int remaining) throws Exception {
        var response = new MockHttpServletResponse();
        FilterChain nested = (req, res) -> {
            try {
                if (remaining > 1) occupy(remaining - 1);
                else {
                    var denied = new MockHttpServletResponse();
                    registry.filter(request("GET"), denied, (ignored, ignoredResponse) -> { throw new AssertionError("over capacity"); }, identity, json);
                    assertThat(denied.getStatus()).isEqualTo(503);
                }
            } catch (Exception failure) { throw new AssertionError(failure); }
        };
        registry.filter(request("POST"), response, nested, identity, json);
        assertThat(response.getStatus()).isEqualTo(200);
    }
    private static final class MutableClock extends Clock {
        Instant now = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
