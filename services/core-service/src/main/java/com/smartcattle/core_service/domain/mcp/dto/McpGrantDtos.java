package com.smartcattle.core_service.domain.mcp.dto;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins.Carrier;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_ASSIGNEES_READ_SCOPE;
import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_READ_SCOPE;

public final class McpGrantDtos {
    private McpGrantDtos() { }
    public static final int MAX_SCOPE_LENGTH = 64;
    private static final Set<String> SCOPES = Set.of(MCP_READ_SCOPE, "mcp.propose", MCP_ASSIGNEES_READ_SCOPE);

    public static boolean validScopes(Set<String> scopes) {
        return scopes != null && !scopes.isEmpty() && SCOPES.containsAll(scopes)
                && (!scopes.contains(MCP_ASSIGNEES_READ_SCOPE) || scopes.contains(MCP_READ_SCOPE));
    }

    /** Bounded human-only projection; never contains OAuth codes or credentials. */
    public record Connection(UUID id, String clientId, String farmName, String scopes,
                             Instant expiresAt, Instant revokedAt) { }

    /** Durable consent binding; no access token, refresh token, authorization code or signing key. */
    public record Grant(UUID id, UUID userId, UUID farmId, String clientId, Set<String> scopes,
                        long userTokenVersion, Instant createdAt, Instant expiresAt, Instant revokedAt, long authenticationGeneration) {
        public Grant(UUID id, UUID userId, UUID farmId, String clientId, Set<String> scopes,
                     long userTokenVersion, Instant createdAt, Instant expiresAt, Instant revokedAt) {
            this(id, userId, farmId, clientId, scopes, userTokenVersion, createdAt, expiresAt, revokedAt, 0);
        }
        public Grant {
            if (id == null || userId == null || farmId == null || clientId == null
                    || !clientId.matches("[A-Za-z0-9._:-]{1,128}") || !validScopes(scopes)
                    || userTokenVersion < 0 || authenticationGeneration < 0 || createdAt == null
                    || expiresAt == null || !expiresAt.isAfter(createdAt))
                throw new IllegalArgumentException("Invalid MCP grant binding");
            scopes = Set.copyOf(scopes);
        }
        @Override public String toString() { return "McpGrant[REDACTED]"; }
    }
    /** Created ONLY after OAuth token signature/issuer/audience/expiry validation by the resource server. */
    public record VerifiedToken(UUID grantId, UUID subject, String clientId, Set<String> scopes, long userTokenVersion,
                                Instant expiresAt) {
        /** Pre-issuance grant checks have no token expiry; never sufficient to create a native session. */
        public VerifiedToken(UUID grantId, UUID subject, String clientId, Set<String> scopes, long userTokenVersion) {
            this(grantId, subject, clientId, scopes, userTokenVersion, null);
        }
        public VerifiedToken { scopes = scopes == null ? Set.of() : Set.copyOf(scopes); }
        @Override public String toString() { return "McpTokenBinding[REDACTED]"; }
    }
    /** Internal authentication adapter result; never a controller/MCP response. */
    public record Authorized(User actor, Context context, Instant grantExpiresAt, AuthenticationOrigin authenticationOrigin) {
        public Authorized(User actor, Context context, Instant grantExpiresAt) {
            this(actor, context, grantExpiresAt, new AuthenticationOrigin(context.actorId(), actor.getTokenVersion(), 0));
        }
        public Authorized(User actor, Context context) { this(actor, context, null); }
        @Override public String toString() { return "McpAuthorizedContext[REDACTED]"; }
    }
    /** Request-local, already-verified identity. Contains no bearer credential and is never a browser session principal. */
    public record HttpIdentity(VerifiedToken binding, Context context, AuthenticationOrigin authenticationOrigin) implements Carrier {
        public HttpIdentity(VerifiedToken binding, Context context) {
            this(binding, context, new AuthenticationOrigin(binding.subject(), binding.userTokenVersion(), 0));
        }
        public HttpIdentity {
            if (binding == null || context == null || !context.actorId().equals(binding.subject())
                    || !context.clientId().equals(binding.clientId()) || !context.scopes().equals(binding.scopes())
                    || authenticationOrigin == null || !authenticationOrigin.userId().equals(binding.subject())
                    || authenticationOrigin.tokenVersion() != binding.userTokenVersion())
                throw new IllegalArgumentException("Invalid MCP authenticated context");
        }
        @Override public String toString() { return "McpHttpIdentity[REDACTED]"; }
    }
}
