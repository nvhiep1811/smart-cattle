package com.smartcattle.core_service.integration.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.*;

class McpOAuthBoundaryFilterTest {
    private final McpOAuthProperties properties = new McpOAuthProperties(URI.create("https://core.example.test/api/v1"),
            URI.create("https://core.example.test/api/v1/mcp"), Path.of("operator.pem"), "fixture-key", List.of(
            new McpOAuthProperties.Client("client", "Client", Set.of(URI.create("https://client.example.test/callback")), Set.of("mcp.read"))), Duration.ofMinutes(15));
    private MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, "/api/v1" + path); request.setContextPath("/api/v1");
        request.setServerName("core.example.test"); request.setServerPort(443); request.setScheme("https"); request.setSecure(true);
        return request;
    }
    @Test void humanFormPagesKeepSameOriginReferrersWithoutChangingMachineEndpointPolicy() throws Exception {
        var filter = new McpOAuthBoundaryFilter(properties);
        for (String path : List.of("/mcp/login", "/mcp/consent", "/mcp/connections", "/approvals/mcp/example")) {
            var response = new MockHttpServletResponse();
            filter.doFilter(request("GET", path), response, (req, res) -> {});
            assertThat(response.getHeaders("Referrer-Policy")).containsExactly("same-origin");
        }
        var machine = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/.well-known/oauth-protected-resource"), machine, (req, res) -> {});
        assertThat(machine.getHeaders("Referrer-Policy")).containsExactly("no-referrer");
    }
    @Test void oauthFormsRequireCanonicalHostAndSameOriginButNativeTokenRequestsCanHaveNoOrigin() throws Exception {
        for (String badHost : List.of("evil.example.test", "localhost")) {
            var request = request("GET", "/mcp/login"); request.setServerName(badHost);
            assertBlocked(request, 400);
        }
        var forged = request("POST", "/mcp/login"); forged.addHeader("Origin", "https://evil.example.test"); assertBlocked(forged, 403);
        var crossSite = request("POST", "/mcp/consent"); crossSite.addHeader("Sec-Fetch-Site", "cross-site"); assertBlocked(crossSite, 403);
        var valid = request("POST", "/oauth2/token"); var response = new MockHttpServletResponse(); var called = new AtomicBoolean();
        new McpOAuthBoundaryFilter(properties).doFilter(valid, response, (req, res) -> called.set(true));
        assertThat(called).isTrue(); assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }
    @Test void oversizedQueryFormAndChunkedBodyStopBeforeParameterParsing() throws Exception {
        var query = request("GET", "/oauth2/authorize"); query.setQueryString("x=" + "x".repeat(8193)); assertBlocked(query, 414);
        var form = request("POST", "/mcp/login"); form.setContent(new byte[16385]); assertBlocked(form, 413);
        var chunked = request("POST", "/oauth2/token"); chunked.setContent(new byte[16385]); chunked.removeHeader("Content-Length"); assertBlocked(chunked, 413);
    }
    @Test void applicationRoutesRemainOutsideThisBrowserBoundary() throws Exception {
        var request = request("POST", "/auth/login"); request.setServerName("localhost"); request.setContent(new byte[16385]);
        var called = new AtomicBoolean(); new McpOAuthBoundaryFilter(properties).doFilter(request, new MockHttpServletResponse(), (req, res) -> called.set(true));
        assertThat(called).isTrue();
    }
    @Test void plaintextAndWrongPortCannotBecomeTrustedThroughForwardingHeaders() throws Exception {
        var insecure = request("GET", "/mcp/login"); insecure.setSecure(false); insecure.setScheme("http"); insecure.setServerPort(80);
        insecure.addHeader("X-Forwarded-Proto", "https"); insecure.addHeader("X-Forwarded-Host", "core.example.test"); assertBlocked(insecure, 400);
        var wrongPort = request("GET", "/mcp/login"); wrongPort.setServerPort(8443); assertBlocked(wrongPort, 400);
    }
    private void assertBlocked(MockHttpServletRequest request, int status) throws Exception {
        var response = new MockHttpServletResponse(); var called = new AtomicBoolean();
        new McpOAuthBoundaryFilter(properties).doFilter(request, response, (req, res) -> called.set(true));
        assertThat(response.getStatus()).isEqualTo(status); assertThat(called).isFalse();
    }
}
