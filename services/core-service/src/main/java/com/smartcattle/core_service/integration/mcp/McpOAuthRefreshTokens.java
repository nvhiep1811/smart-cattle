package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpRefreshTokenRepository;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthRefreshTokens {
    private static final int TOKEN_BYTES = 32;
    private final SecureRandom random = new SecureRandom();
    private final McpRefreshTokenRepository tokens;
    private final McpGrantRepository grants;
    private final McpGrantAccessService access;
    private final McpOAuthProperties properties;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final MeterRegistry meters;

    public McpOAuthRefreshTokens(McpRefreshTokenRepository tokens, McpGrantRepository grants, McpGrantAccessService access,
            McpOAuthProperties properties, @Qualifier("mcpUtcClock") Clock clock, PlatformTransactionManager transactions,
            MeterRegistry meters) {
        this.tokens = tokens;
        this.grants = grants;
        this.access = access;
        this.properties = properties;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.meters = meters;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OAuth2RefreshToken issue(Grant grant) {
        if (!properties.refreshEnabled(grant.clientId()) || !tokens.lockGrant(grant.id())) throw invalidGrant();
        requireCurrent(grant);
        return newToken(grant, clock.instant());
    }

    record Rotation(OAuth2AccessToken access, OAuth2RefreshToken refresh) { }

    private enum Result {
        OK, INVALID_BINDING, INVALID_TARGET, GRANT_REVOKED, GRANT_EXPIRED, REPLAY, IDLE_EXPIRED, INVALID_SCOPE, ACCESS_DENIED
    }

    Rotation rotate(String clientId, String secret, String resource, Set<String> requestedScopes,
            BiFunction<Grant, Set<String>, OAuth2AccessToken> mint) {
        if (!properties.refreshEnabled(clientId) || !secret.matches("[A-Za-z0-9_-]{43}")) throw reject(Result.INVALID_BINDING);
        String currentResource = properties.resource().toString();
        if (resource != null && !currentResource.equals(resource)) {
            recordResult(Result.INVALID_TARGET);
            throw error("invalid_target");
        }
        byte[] key = digest(secret);
        var rotation = transaction.execute(status -> {
            var initial = tokens.find(key).orElseThrow(() -> reject(Result.INVALID_BINDING));
            if (!tokens.lockGrant(initial.grantId())) throw reject(Result.INVALID_BINDING);
            // Do not use a token snapshot read before acquiring the lock.
            var stored = tokens.find(key).orElseThrow(() -> reject(Result.INVALID_BINDING));
            var grant = grants.find(stored.grantId()).orElseThrow(() -> reject(Result.INVALID_BINDING));
            Instant now = clock.instant();
            if (!grant.clientId().equals(clientId) || !stored.resource().equals(currentResource)) throw reject(Result.INVALID_BINDING);
            if (grant.revokedAt() != null) throw reject(Result.GRANT_REVOKED);
            if (!grant.expiresAt().isAfter(now)) throw reject(Result.GRANT_EXPIRED);
            if (stored.consumed()) {
                grants.revoke(grant.id(), grant.userId(), now);
                return null;
            }
            if (!stored.idleExpiry().isAfter(now)) throw reject(Result.IDLE_EXPIRED);
            var scopes = requestedScopes == null ? grant.scopes() : requestedScopes;
            if (!McpGrantDtos.validScopes(scopes) || !grant.scopes().containsAll(scopes)) {
                recordResult(Result.INVALID_SCOPE);
                throw error("invalid_scope");
            }
            try {
                requireCurrent(grant);
            } catch (OAuth2AuthenticationException denied) {
                recordResult(Result.ACCESS_DENIED);
                throw denied;
            }
            var accessToken = mint.apply(grant, scopes);
            tokens.consume(key, now);
            return new Rotation(accessToken, newToken(grant, now));
        });
        // A replay's grant revocation must commit before returning the OAuth protocol error.
        if (rotation == null) throw reject(Result.REPLAY);
        recordResult(Result.OK);
        return rotation;
    }

    private OAuth2AuthenticationException reject(Result result) {
        recordResult(result);
        return invalidGrant();
    }

    private void recordResult(Result result) {
        String outcome = result == Result.OK ? "rotated" : "rejected";
        String reason = result.name().toLowerCase(Locale.ROOT);
        meters.counter("mcp.oauth.refresh.requests", "outcome", outcome, "reason", reason).increment();
        if (result == Result.REPLAY) {
            // Count/log only after the replay's revocation has committed.
            log.warn("MCP OAuth refresh outcome={} reason={}", outcome, reason);
        } else {
            log.debug("MCP OAuth refresh outcome={} reason={}", outcome, reason);
        }
    }

    private OAuth2RefreshToken newToken(Grant grant, Instant now) {
        Instant idleExpiry = now.plus(properties.refreshIdleTimeout());
        Instant deadline = idleExpiry.isBefore(grant.expiresAt()) ? idleExpiry : grant.expiresAt();
        if (!deadline.isAfter(now)) throw invalidGrant();
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.insert(digest(secret), grant.id(), properties.resource().toString(), now, deadline, grant.expiresAt());
        return new OAuth2RefreshToken(secret, now, deadline);
    }

    private void requireCurrent(Grant grant) {
        try {
            access.requireRefreshable(new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), grant.scopes(), grant.userTokenVersion()));
        } catch (AppException denied) {
            throw invalidGrant();
        }
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("Required SHA-256 digest unavailable", missing);
        }
    }

    private static OAuth2AuthenticationException invalidGrant() {
        return error("invalid_grant");
    }

    static OAuth2AuthenticationException error(String code) {
        return new OAuth2AuthenticationException(new OAuth2Error(code));
    }
}
