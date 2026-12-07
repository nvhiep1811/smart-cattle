package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.repository.McpRefreshTokenRepository;
import com.smartcattle.core_service.domain.mcp.repository.McpRefreshTokenRepository.Stored;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpOAuthRefreshIdleTimeoutTest {
    private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    private static final String ISSUER = "https://issuer.example.test/api/v1";
    private static final String RESOURCE = ISSUER + "/mcp";
    private static final String CLIENT = "fixture-client";

    @ParameterizedTest
    @CsvSource({
            ",2026-12-09T00:00:00Z,2026-12-02T01:00:00Z",
            "PT15M,2026-12-09T00:00:00Z,2026-12-02T00:15:00Z",
            "P1D,2026-12-09T00:00:00Z,2026-12-03T00:00:00Z",
            "P1D,2026-12-02T12:00:00Z,2026-12-02T12:00:00Z",
            "P30D,2027-01-05T00:00:00Z,2027-01-01T00:00:00Z"
    })
    void issuedTokenUsesConfiguredIdleDeadlineButNeverOutlivesGrant(String timeout, Instant grantExpiry, Instant expected) {
        var grant = grant(grantExpiry, null);
        var tokens = mock(McpRefreshTokenRepository.class);
        when(tokens.lockGrant(grant.id())).thenReturn(true);
        var service = service(timeout, tokens, mock(McpGrantRepository.class));

        assertThat(service.issue(grant).getExpiresAt()).isEqualTo(expected);
        verify(tokens).insert(any(byte[].class), eq(grant.id()), eq(RESOURCE), eq(NOW), eq(expected), eq(grantExpiry));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "-PT15M", "PT5M", "PT14M59S", "P30DT1S", "P31D"})
    void rejectsIdleTimeoutOutsideAllowedRange(String timeout) {
        assertThatThrownBy(() -> properties(timeout)).isInstanceOf(BindException.class);
    }

    @Test
    void rotationUsesNewIdleTimeoutForTheReplacementToken() {
        var grant = grant(Instant.parse("2026-12-09T00:00:00Z"), null);
        var store = mock(McpRefreshTokenRepository.class);
        var grants = mock(McpGrantRepository.class);
        var service = service("P1D", store, grants);
        when(store.find(any(byte[].class))).thenReturn(Optional.of(
                new Stored(grant.id(), RESOURCE, Instant.parse("2026-12-02T00:01:00Z"), false)));
        when(store.lockGrant(grant.id())).thenReturn(true);
        when(grants.find(grant.id())).thenReturn(Optional.of(grant));

        var rotation = service.rotate(CLIENT, "A".repeat(43), RESOURCE, null,
                (binding, scopes) -> new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                        "fixture-token", NOW, NOW.plusSeconds(300), scopes));

        assertThat(rotation.refresh().getExpiresAt()).isEqualTo(Instant.parse("2026-12-03T00:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-02T00:00:00Z,",
            "2026-12-02T00:01:00Z,2026-12-01T23:59:00Z"
    })
    void longerIdlePolicyDoesNotReviveExpiredOrRevokedCredentials(Instant storedExpiry, Instant revokedAt) {
        var grant = grant(Instant.parse("2026-12-09T00:00:00Z"), revokedAt);
        var store = mock(McpRefreshTokenRepository.class);
        var grants = mock(McpGrantRepository.class);
        var service = service("P1D", store, grants);
        when(store.find(any(byte[].class))).thenReturn(Optional.of(new Stored(grant.id(), RESOURCE, storedExpiry, false)));
        when(store.lockGrant(grant.id())).thenReturn(true);
        when(grants.find(grant.id())).thenReturn(Optional.of(grant));

        assertThatThrownBy(() -> service.rotate(CLIENT, "A".repeat(43), RESOURCE, null, (binding, scopes) -> {
            throw new AssertionError("An expired or revoked credential must not mint access");
        })).isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                error -> assertThat(error.getError().getErrorCode()).isEqualTo("invalid_grant"));
    }

    private static McpOAuthRefreshTokens service(String timeout, McpRefreshTokenRepository tokens, McpGrantRepository grants) {
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new McpOAuthRefreshTokens(tokens, grants, mock(McpGrantAccessService.class), properties(timeout),
                Clock.fixed(NOW, ZoneOffset.UTC), transactions, new SimpleMeterRegistry());
    }

    private static McpOAuthProperties properties(String timeout) {
        var environment = new MockEnvironment()
                .withProperty("app.mcp.oauth.issuer", ISSUER)
                .withProperty("app.mcp.oauth.resource", RESOURCE)
                .withProperty("app.mcp.oauth.signing-key-file", "fixture.pem")
                .withProperty("app.mcp.oauth.key-id", "fixture")
                .withProperty("app.mcp.oauth.clients[0].id", CLIENT)
                .withProperty("app.mcp.oauth.clients[0].name", "Fixture")
                .withProperty("app.mcp.oauth.clients[0].refresh-enabled", "true")
                .withProperty("app.mcp.oauth.clients[0].redirect-uris[0]", "https://client.example.test/callback")
                .withProperty("app.mcp.oauth.clients[0].scopes[0]", "mcp.read");
        if (timeout != null) environment.setProperty("app.mcp.oauth.refresh-idle-timeout", timeout);
        return Binder.get(environment).bind("app.mcp.oauth", Bindable.of(McpOAuthProperties.class)).get();
    }

    private static Grant grant(Instant expiresAt, Instant revokedAt) {
        return new Grant(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), CLIENT, Set.of("mcp.read"),
                0L, Instant.parse("2026-12-01T00:00:00Z"), expiresAt, revokedAt);
    }
}
