package com.smartcattle.tools.ai;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MockServlet transport only: no listening port, user data or business tools. */
@SpringBootTest(classes = DependencyCompatibilityTest.Probe.class, properties = {
        "spring.ai.model.chat=none", "spring.ai.mcp.server.enabled=true",
        "spring.ai.mcp.server.protocol=STATELESS", "spring.ai.mcp.server.type=SYNC",
        "spring.ai.mcp.server.annotation-scanner.enabled=false",
        "spring.ai.mcp.server.capabilities.resource=false",
        "spring.ai.mcp.server.capabilities.prompt=false",
        "spring.ai.mcp.server.capabilities.completion=false"})
@AutoConfigureMockMvc
class McpProtocolCompatibilityTest {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;

    @Test
    void characterizeNegotiationForTheBriefsProtocolRevision() throws Exception {
        String request = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                  "protocolVersion":"2026-07-28","capabilities":{},
                  "clientInfo":{"name":"smartcattle-compatibility-probe","version":"1"}}}
                """;
        String response = mvc.perform(post("/mcp").contentType("application/json")
                        .accept("application/json", "text/event-stream").content(request))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(response).path("result").path("protocolVersion").asText())
                .isEqualTo("2025-11-25");
    }
}
