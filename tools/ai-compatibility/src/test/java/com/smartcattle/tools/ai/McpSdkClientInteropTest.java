package com.smartcattle.tools.ai;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SDK-to-WebMVC loopback only, no Core/auth/provider/data. Not external-client acceptance. */
@SpringBootTest(classes = McpSdkClientInteropTest.Probe.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "spring.ai.mcp.server.enabled=true",
                "spring.ai.mcp.server.protocol=STATELESS", "spring.ai.mcp.server.type=SYNC",
                "spring.ai.mcp.server.annotation-scanner.enabled=false",
                "spring.ai.mcp.server.capabilities.resource=false", "spring.ai.mcp.server.capabilities.prompt=false",
                "spring.ai.mcp.server.capabilities.completion=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class McpSdkClientInteropTest {
    @LocalServerPort int port;

    @Test void officialClientNegotiatesAndListsAndCallsTheFixtureTool() {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
                .endpoint("/mcp").openConnectionOnStartup(false).resumableStreams(false)
                .clientBuilder(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER))
                .connectTimeout(Duration.ofSeconds(3)).build();
        try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(5)).build()) {
            assertThat(client.initialize().protocolVersion()).isEqualTo("2025-11-25");
            assertThat(client.listTools().tools()).extracting(Tool::name).containsExactly("fixture.read");
            var result = client.callTool(new CallToolRequest("fixture.read", Map.of()));
            assertThat(result.isError()).isFalse();
            assertThat(result.structuredContent()).isEqualTo(Map.of("fixture", true));
            assertThatThrownBy(() -> client.callTool(new CallToolRequest("fixture.execute", Map.of())))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @SpringBootConfiguration @EnableAutoConfiguration
    static class Probe {
        @Bean List<SyncToolSpecification> fixtureTools() {
            var tool = Tool.builder("fixture.read", Map.of("type", "object", "properties", Map.of(),
                    "additionalProperties", false)).description("Read a fake fixture, no domain side effects").build();
            return List.of(new SyncToolSpecification(tool, (context, call) -> CallToolResult.builder()
                    .isError(false).structuredContent(Map.of("fixture", true)).addTextContent("Fixture only").build()));
        }
    }
}
