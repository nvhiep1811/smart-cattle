package com.smartcattle.core_service.integration.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class McpOAuthPropertiesTest {
    private static final URI ISSUER = URI.create("https://core.example.test/api/v1");
    private static final URI RESOURCE = URI.create(ISSUER + "/mcp");
    private McpOAuthProperties create(URI issuer, URI resource, List<McpOAuthProperties.Client> clients) {
        return new McpOAuthProperties(issuer, resource, Path.of("operator-key.pem"), "fixture-rsa-key", clients, Duration.ofMinutes(15));
    }
    private McpOAuthProperties.Client client(String id, String redirect) {
        return new McpOAuthProperties.Client(id, "Fixture client", Set.of(URI.create(redirect)), Set.of("mcp.read"));
    }
    @Test void configuredClientsRequireExplicitRedirectsAndScopes() {
        var config = create(ISSUER, RESOURCE, List.of(client("public-client", "https://client.example.test/callback")));
        assertThat(config.clients()).hasSize(1);
        assertThat(config.resource()).isEqualTo(RESOURCE);
        assertThat(config.toString()).doesNotContain("operator-key.pem");
        assertThatThrownBy(() -> config.clients().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void publicRefreshDiscoveryRejectsAClientThatHasNotOptedIntoRefresh() {
        var environment = new MockEnvironment()
                .withProperty("app.mcp.oauth.issuer", ISSUER.toString())
                .withProperty("app.mcp.oauth.resource", RESOURCE.toString())
                .withProperty("app.mcp.oauth.signing-key-file", "fixture-key.pem")
                .withProperty("app.mcp.oauth.key-id", "fixture")
                .withProperty("app.mcp.oauth.advertise-offline-access-in-resource-metadata", "true")
                .withProperty("app.mcp.oauth.clients[0].id", "refresh-pilot")
                .withProperty("app.mcp.oauth.clients[0].name", "Refresh pilot")
                .withProperty("app.mcp.oauth.clients[0].redirect-uris[0]", "https://client.example.test/callback")
                .withProperty("app.mcp.oauth.clients[0].scopes[0]", "mcp.read")
                .withProperty("app.mcp.oauth.clients[0].refresh-enabled", "true")
                .withProperty("app.mcp.oauth.clients[1].id", "ordinary-client")
                .withProperty("app.mcp.oauth.clients[1].name", "Ordinary client")
                .withProperty("app.mcp.oauth.clients[1].redirect-uris[0]", "https://another.example.test/callback")
                .withProperty("app.mcp.oauth.clients[1].scopes[0]", "mcp.read");
        assertThatThrownBy(() -> Binder.get(environment).bind("app.mcp.oauth", Bindable.of(McpOAuthProperties.class)).get())
                .isInstanceOf(BindException.class)
                .hasRootCauseMessage("MCP offline access discovery requires refresh to be enabled for every registered client");
    }
    @Test void issuerAndResourceCannotBeDerivedFromUntrustedForwardingHeadersOrWrongPaths() {
        for (String issuer : List.of("http://core.example.test/api/v1", "https://u@core.example.test/api/v1",
                "https://core.example.test/api/v1/../v2", "https://core.example.test/api/v1?query=x")) {
            assertThatThrownBy(() -> create(URI.create(issuer), RESOURCE, List.of(client("client", "https://client.example.test/callback"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> create(ISSUER, URI.create("https://other.example.test/mcp"), List.of(client("client", "https://client.example.test/callback"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void registrationRejectsWildcardsFragmentsPlaintextRemoteAndDuplicateClients() {
        for (String redirect : List.of("https://client.example.test/*", "https://client.example.test/callback#token",
                "https://user@client.example.test/callback", "http://client.example.test/callback", "http://localhost/callback")) {
            assertThatThrownBy(() -> client("client", redirect)).isInstanceOf(IllegalArgumentException.class);
        }
        var registered = client("client", "https://client.example.test/callback");
        assertThatThrownBy(() -> create(ISSUER, RESOURCE, List.of(registered, registered))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(ISSUER, RESOURCE, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new McpOAuthProperties.Client("client", "Name", registered.redirectUris(), Set.of("openid")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void fixedPortLoopbackPublicClientsAreExplicitlyRegisteredNotDynamicallyAccepted() {
        assertThat(client("inspector", "http://127.0.0.1:6274/callback").redirectUris()).hasSize(1);
        assertThatThrownBy(() -> client("client", "http://127.0.0.2:6274/callback")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void assigneeScopeRequiresTheBaseReadScopeAtRegistration() {
        var redirect = Set.of(URI.create("https://client.example.test/callback"));
        assertThatThrownBy(() -> new McpOAuthProperties.Client("directory", "Fixture directory",
                redirect, Set.of("mcp.assignees.read")))
                .isInstanceOf(IllegalArgumentException.class);
        var configured = new McpOAuthProperties.Client("directory", "Fixture directory",
                redirect, Set.of("mcp.read", "mcp.assignees.read"));
        assertThat(configured.scopes()).containsExactlyInAnyOrder("mcp.read", "mcp.assignees.read");
    }
}
