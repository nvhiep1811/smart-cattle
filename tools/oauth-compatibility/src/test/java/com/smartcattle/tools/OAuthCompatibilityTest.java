package com.smartcattle.tools;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Library protocol only. Consent is deliberately disabled here; this is NOT Core authorization acceptance. */
@SpringBootTest(classes = OAuthCompatibilityTest.Probe.class, properties = "spring.config.location=optional:classpath:/oauth-probe-only.properties")
@AutoConfigureMockMvc
class OAuthCompatibilityTest {
    private static final String ISSUER = "https://oauth-probe.example.test";
    private static final String CLIENT = "fixture-public-client";
    private static final String REDIRECT = "https://client.example.test/callback";
    private static final String RESOURCE = ISSUER + "/api/v1/mcp";
    private static final String VERIFIER = "fixture-verifier-long-enough-for-pkce-0123456789abcdef";
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired KeyPair fixtureKeys;

    @Test void metadataUsesConfiguredIssuerAndAdvertisesS256() throws Exception {
        var response = mvc.perform(get("/.well-known/oauth-authorization-server")).andExpect(status().isOk()).andReturn().getResponse();
        var metadata = json.readTree(response.getContentAsString());
        assertThat(metadata.path("issuer").asText()).isEqualTo(ISSUER);
        assertThat(metadata.path("code_challenge_methods_supported").toString()).contains("S256");
    }

    @Test void publicClientWithoutPkceCannotObtainAuthorizationCode() throws Exception {
        var response = mvc.perform(get("/oauth2/authorize").with(user("fixture-user"))
                .queryParam("response_type", "code").queryParam("client_id", CLIENT).queryParam("redirect_uri", REDIRECT)
                .queryParam("scope", "mcp.read").queryParam("state", "fixture-state")).andReturn().getResponse();
        assertThat(response.getStatus()).isIn(302, 400);
        assertThat(response.getHeader("Location") == null ? response.getErrorMessage() : response.getHeader("Location"))
                .contains("invalid_request").doesNotContain("code=");
    }

    @Test void s256CodeExchangesOnceAndDefaultAudienceNeedsExplicitMcpCustomization() throws Exception {
        String code = authorize();
        var response = mvc.perform(token(code, VERIFIER)).andExpect(status().isOk()).andReturn().getResponse();
        String accessToken = json.readTree(response.getContentAsString()).path("access_token").asText();
        var jwt = NimbusJwtDecoder.withPublicKey((RSAPublicKey) fixtureKeys.getPublic()).build().decode(accessToken);
        assertThat(jwt.getIssuer().toString()).isEqualTo(ISSUER);
        // Characterization: merely adding AS does NOT implement RFC8707 resource binding.
        assertThat(jwt.getAudience()).containsExactly(CLIENT).doesNotContain(RESOURCE);
        mvc.perform(token(code, VERIFIER)).andExpect(status().isBadRequest());
    }

    @Test void wrongVerifierCannotExchangeCode() throws Exception {
        mvc.perform(token(authorize(), "different-fixture-verifier-0123456789abcdef0123456789"))
                .andExpect(status().isBadRequest());
    }

    private String authorize() throws Exception {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        var response = mvc.perform(get("/oauth2/authorize").with(user("fixture-user"))
                .queryParam("response_type", "code").queryParam("client_id", CLIENT).queryParam("redirect_uri", REDIRECT)
                .queryParam("scope", "mcp.read").queryParam("state", "fixture-state").queryParam("resource", RESOURCE)
                .queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256"))
                .andExpect(status().isFound()).andReturn().getResponse();
        String location = response.getHeader("Location");
        assertThat(location).startsWith(REDIRECT).doesNotContain("error=");
        String code = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("code");
        assertThat(code).isNotBlank();
        return code;
    }
    private MockHttpServletRequestBuilder token(String code, String verifier) {
        return post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code").param("client_id", CLIENT)
                .param("redirect_uri", REDIRECT).param("code", code).param("code_verifier", verifier);
    }

    @SpringBootConfiguration @EnableAutoConfiguration
    static class Probe {
        @Bean @Order(1) SecurityFilterChain authorization(HttpSecurity http) throws Exception {
            http.oauth2AuthorizationServer(server -> http.securityMatcher(server.getEndpointsMatcher()))
                    .authorizeHttpRequests(requests -> requests.anyRequest().authenticated());
            return http.build();
        }
        @Bean @Order(2) SecurityFilterChain rest(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(requests -> requests.anyRequest().denyAll()).build();
        }
        @Bean RegisteredClientRepository clients() {
            return new InMemoryRegisteredClientRepository(RegisteredClient.withId("fixture-public-client-record")
                    .clientId(CLIENT).clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(REDIRECT)
                    .scope("mcp.read").clientSettings(ClientSettings.builder().requireProofKey(true)
                            .requireAuthorizationConsent(false).build()).build());
        }
        @Bean KeyPair fixtureKeys() throws Exception {
            var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); return generator.generateKeyPair();
        }
        @Bean JWKSource<SecurityContext> signing(KeyPair fixtureKeys) {
            var key = new RSAKey.Builder((RSAPublicKey) fixtureKeys.getPublic()).privateKey((RSAPrivateKey) fixtureKeys.getPrivate())
                    .keyID(UUID.randomUUID().toString()).build();
            return new ImmutableJWKSet<>(new JWKSet(key));
        }
        @Bean AuthorizationServerSettings settings() { return AuthorizationServerSettings.builder().issuer(ISSUER).build(); }
    }
}
