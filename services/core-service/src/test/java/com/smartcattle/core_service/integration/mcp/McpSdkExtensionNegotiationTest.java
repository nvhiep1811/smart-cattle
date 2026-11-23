package com.smartcattle.core_service.integration.mcp;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Test the actual SDK codec, not a private alias for the standard extensions field. */
class McpSdkExtensionNegotiationTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final JacksonMcpJsonMapper mapper = new JacksonMcpJsonMapper(json);
    private static final String WIRE = """
            {"extensions":{"io.modelcontextprotocol/ui":{"mimeTypes":["text/html;profile=mcp-app"]}},
             "experimental":{"smartcattle-fixture":{}}}
            """;

    @Test void clientCapabilityRoundTripPreservesStandardAppsNegotiation() throws Exception {
        var capabilities = mapper.readValue(WIRE, new TypeRef<ClientCapabilities>() { });
        var result = json.readTree(mapper.writeValueAsString(capabilities));
        assertThat(result.at("/extensions/io.modelcontextprotocol~1ui/mimeTypes/0").asString())
                .isEqualTo("text/html;profile=mcp-app");
        assertThat(result.at("/experimental/smartcattle-fixture").isObject()).isTrue();
    }

    @Test void serverCapabilityRoundTripPreservesStandardAppsNegotiation() throws Exception {
        var capabilities = mapper.readValue(WIRE, new TypeRef<ServerCapabilities>() { });
        var result = json.readTree(mapper.writeValueAsString(capabilities));
        assertThat(result.at("/extensions/io.modelcontextprotocol~1ui/mimeTypes/0").asString())
                .isEqualTo("text/html;profile=mcp-app");
        assertThat(result.at("/experimental/smartcattle-fixture").isObject()).isTrue();
    }
}
