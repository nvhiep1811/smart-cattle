package com.smartcattle.core_service.testsupport.mcp;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NativeBrowserFixtureTest {
    @Test void addressIsLoopbackStableWithinCaseAndDifferentAcrossCases() throws Exception {
        try (var first = new NativeBrowserFixture(); var second = new NativeBrowserFixture()) {
            assertThat(InetAddress.getByName(first.remoteAddress()).isLoopbackAddress()).isTrue();
            assertThat(first.remoteAddress()).isEqualTo(first.remoteAddress()).isNotEqualTo(second.remoteAddress());
        }
    }

    @Test void usesActualSocketSourceAndClosesOwnedBrowser() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRemoteAddress().getAddress().getHostAddress().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        HttpClient client;
        try (var fixture = new NativeBrowserFixture()) {
            client = fixture.browser(null, null);
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            for (int attempt = 0; attempt < 6; attempt++) {
                assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo(fixture.remoteAddress());
            }
        } finally { server.stop(0); }
        assertThat(client.isTerminated()).isTrue();
    }
}
