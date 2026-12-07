package com.smartcattle.core_service.integration.mcp;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class McpTokenCodecTest {
    private static final Instant NOW = Instant.parse("2026-10-13T16:00:00Z");
    private static final String ISSUER = "https://auth.example.test/api/v1";
    private static final String RESOURCE = "https://auth.example.test/api/v1/mcp";
    private static final UUID USER = UUID.randomUUID(), GRANT = UUID.randomUUID();
    private static KeyPair keys;
    private static NimbusJwtEncoder signer;
    @BeforeAll static void signingFixture() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); keys = generator.generateKeyPair();
        signer = signer(keys);
    }
    private static NimbusJwtEncoder signer(KeyPair pair) {
        var key = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey((RSAPrivateKey) pair.getPrivate()).keyID("fixture-key").build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }
    private McpTokenCodec codec() {
        return new McpTokenCodec((RSAPublicKey) keys.getPublic(), URI.create(ISSUER), URI.create(RESOURCE), Clock.fixed(NOW, ZoneOffset.UTC));
    }
    private JwtClaimsSet.Builder claims() {
        return JwtClaimsSet.builder().issuer(ISSUER).subject(USER.toString()).audience(List.of(RESOURCE))
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299)).claim("client_id", "fixture-client")
                .claim("scope", "mcp.read").claim("mcp_grant_id", GRANT.toString()).claim("user_token_version", 3);
    }
    private String sign(JwtClaimsSet.Builder claims, String type) {
        return signer.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).type(type).build(), claims.build())).getTokenValue();
    }
    @Test void signedMcpAccessTokenProducesOnlyTheVerifiedGrantBinding() {
        var verified = codec().decode(sign(claims(), "at+jwt"));
        assertThat(verified.subject()).isEqualTo(USER);
        assertThat(verified.grantId()).isEqualTo(GRANT);
        assertThat(verified.scopes()).containsExactly("mcp.read");
        assertThat(verified.userTokenVersion()).isEqualTo(3);
        assertThat(verified.toString()).doesNotContain(USER.toString(), "fixture-client");
    }
    @Test void validatedExpiryRemainsAvailableToBoundStatefulTransportLifetime() {
        var verified = codec().decode(sign(claims(), "at+jwt"));
        assertThat(verified).hasFieldOrPropertyWithValue("expiresAt", NOW.plusSeconds(299));
    }
    @Test void replacingSigningMaterialRejectsAnUnexpiredOldTokenAndAcceptsANewToken() throws Exception {
        var oldToken = sign(claims(), "at+jwt");
        assertThat(codec().decode(oldToken).grantId()).isEqualTo(GRANT);

        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var replacement = generator.generateKeyPair();
        var replacementKey = new RSAKey.Builder((RSAPublicKey) replacement.getPublic())
                .privateKey((RSAPrivateKey) replacement.getPrivate()).keyID("replacement-fixture-key").build();
        var newSigner = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(replacementKey)));
        var newToken = newSigner.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).type("at+jwt").build(), claims().build())).getTokenValue();
        var rotated = new McpTokenCodec((RSAPublicKey) replacement.getPublic(), URI.create(ISSUER),
                URI.create(RESOURCE), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> rotated.decode(oldToken)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        assertThat(rotated.decode(newToken).grantId()).isEqualTo(GRANT);
    }
    @Test void wrongIssuerAudienceTypeAndFutureIssuedAtAreRejected() {
        for (var invalid : List.of(claims().issuer("https://other.example.test"), claims().audience(List.of("other-api")),
                claims().audience(List.of(RESOURCE, "other-api")), claims().issuedAt(NOW.plusSeconds(40)))) {
            assertThatThrownBy(() -> codec().decode(sign(invalid, "at+jwt"))).isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> codec().decode(sign(claims(), "JWT"))).isInstanceOf(AppException.class);
    }
    @Test void expiryIsStrictAndLifetimeCannotExceedFiveMinutes() {
        for (var invalid : List.of(claims().issuedAt(NOW.minusSeconds(10)).expiresAt(NOW.minusSeconds(1)),
                claims().expiresAt(NOW), claims().expiresAt(NOW.plusSeconds(300)))) {
            assertThatThrownBy(() -> codec().decode(sign(invalid, "at+jwt"))).isInstanceOf(AppException.class);
        }
    }
    @Test void missingOrInvalidBindingClaimsAndWildcardsAreRejected() {
        for (var invalid : List.of(claims().subject("1-1-1-1-1"), claims().claim("mcp_grant_id", "1-1-1-1-1"),
                claims().claims(values -> values.remove("mcp_grant_id")), claims().claim("client_id", ""), claims().claim("scope", "*"),
                claims().claim("scope", "mcp.read mcp.read"), claims().claim("scope", List.of("mcp.read")),
                claims().claim("user_token_version", 3.5))) {
            assertThatThrownBy(() -> codec().decode(sign(invalid, "at+jwt"))).isInstanceOf(AppException.class);
        }
    }
    @Test void unrelatedSigningKeyAndMalformedOrOversizedTokensAreRejected() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        String forged = signer(generator.generateKeyPair()).encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).type("at+jwt").build(), claims().build())).getTokenValue();
        assertThatThrownBy(() -> codec().decode(forged)).isInstanceOf(AppException.class);
        for (String invalid : List.of("", "broken", "x".repeat(8193))) {
            assertThatThrownBy(() -> codec().decode(invalid)).isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> codec().decode(null)).isInstanceOf(AppException.class);
    }
    @Test void portableVersionScalarPreservesTheLongRangeButRejectsNoncanonicalNumbers() {
        assertThat(codec().decode(sign(claims().claim("user_token_version", "9223372036854775807"), "at+jwt"))
                .userTokenVersion()).isEqualTo(Long.MAX_VALUE);
        for (String invalid : List.of("-1", "+1", "01", "1.0", "NaN", "9223372036854775808", "", " 1")) {
            assertThatThrownBy(() -> codec().decode(sign(claims().claim("user_token_version", invalid), "at+jwt")))
                    .isInstanceOf(AppException.class);
        }
    }
}
