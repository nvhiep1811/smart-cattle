package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.math.BigInteger;
import java.net.URI;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Separate OAuth access-token trust boundary. Never delegates to the application's JwtService. */
public final class McpTokenCodec {
    private final NimbusJwtDecoder decoder;
    private final String resource;
    private final Clock clock;
    public McpTokenCodec(RSAPublicKey key, URI issuer, URI resource, Clock clock) {
        if (key == null || key.getModulus().bitLength() < 2048 || clock == null
                || !canonicalHttps(issuer) || !canonicalHttps(resource))
            throw new IllegalArgumentException("Invalid MCP token trust configuration");
        this.resource = resource.toString(); this.clock = clock;
        // We explicitly validate at+jwt below, rather than accepting Nimbus's legacy JWT type.
        this.decoder = NimbusJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256)
                .validateType(false).build();
        var timestamps = new JwtTimestampValidator(Duration.ofSeconds(30));
        timestamps.setClock(clock);
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(issuer.toString())));
    }
    public VerifiedToken decode(String bearer) {
        if (bearer == null || bearer.length() > 8192 || !bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))
            throw unauthorized();
        try {
            Jwt jwt = decoder.decode(bearer);
            if (!"at+jwt".equals(jwt.getHeaders().get("typ")) || !List.of(resource).equals(jwt.getAudience())
                    || jwt.getIssuedAt() == null || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(clock.instant()) || !jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                    || jwt.getIssuedAt().isAfter(clock.instant().plusSeconds(30))
                    || Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).compareTo(Duration.ofMinutes(5)) > 0)
                throw unauthorized();
            UUID subject = uuid(jwt.getSubject());
            UUID grant = uuid(jwt.getClaims().get("mcp_grant_id"));
            Object clientClaim = jwt.getClaims().get("client_id"), scopeClaim = jwt.getClaims().get("scope");
            if (!(clientClaim instanceof String client) || !client.matches("[A-Za-z0-9._:-]{1,128}")
                    || !(scopeClaim instanceof String scope) || scope.isBlank() || scope.length() > McpGrantDtos.MAX_SCOPE_LENGTH)
                throw unauthorized();
            var scopeNames = Arrays.asList(scope.split(" ", -1));
            Set<String> scopes = Set.copyOf(scopeNames);
            if (scopes.size() != scopeNames.size() || !McpGrantDtos.validScopes(scopes)) throw unauthorized();
            Object versionClaim = jwt.getClaims().get("user_token_version");
            boolean canonicalString = versionClaim instanceof String versionText && versionText.matches("0|[1-9][0-9]{0,18}");
            if (!(canonicalString || versionClaim instanceof Byte || versionClaim instanceof Short || versionClaim instanceof Integer
                    || versionClaim instanceof Long || versionClaim instanceof BigInteger)) throw unauthorized();
            long version = new BigInteger(versionClaim.toString()).longValueExact();
            if (version < 0) throw unauthorized();
            return new VerifiedToken(grant, subject, client, scopes, version, jwt.getExpiresAt());
        } catch (JwtException | IllegalArgumentException | ArithmeticException exception) {
            // No attached cause: native exceptions can contain claims/token fragments.
            throw unauthorized();
        }
    }
    private UUID uuid(Object claim) {
        if (!(claim instanceof String value)) throw unauthorized();
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw unauthorized();
        return id;
    }
    private static boolean canonicalHttps(URI uri) {
        return uri != null && "https".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getFragment() == null
                && uri.equals(uri.normalize()) && !uri.toString().contains("%");
    }
    private AppException unauthorized() { return new AppException(ErrorCode.UNAUTHORIZED); }
}
