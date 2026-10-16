package com.smartcattle.tools.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Characterizes the proposed dependency set without Core, credentials, DB or provider I/O. */
@SpringBootTest(classes = DependencyCompatibilityTest.Probe.class, properties = {
        "spring.ai.model.chat=none", "spring.ai.mcp.server.enabled=false",
        "spring.ai.mcp.server.annotation-scanner.enabled=false"})
@AutoConfigureMockMvc
class DependencyCompatibilityTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Probe { }

    @Autowired JsonMapper json;
    @Autowired MockMvc mvc;

    @Test
    void jacksonThreeAndLegacyTwoParseTheSameBusinessPayload() throws Exception {
        String fixture = "{\"resourceId\":\"00000000-0000-0000-0000-000000000001\",\"quantity\":1.25}";
        assertThat(json.readTree(fixture).path("quantity").decimalValue()).isEqualByComparingTo("1.25");
        assertThat(new ObjectMapper().readTree(fixture).path("quantity").decimalValue())
                .isEqualByComparingTo("1.25");
    }

    @Test
    void allFourOfficialAdaptersLinkAgainstThisBootClasspath() {
        assertThat(ChatModel.class).isAssignableFrom(OpenAiChatModel.class);
        assertThat(ChatModel.class).isAssignableFrom(AnthropicChatModel.class);
        assertThat(ChatModel.class).isAssignableFrom(GoogleGenAiChatModel.class);
        assertThat(ChatModel.class).isAssignableFrom(DeepSeekChatModel.class);
    }

    @Test
    void disabledMcpDoesNotRegisterAnAnonymousTransport() throws Exception {
        mvc.perform(post("/mcp").contentType("application/json")
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().isNotFound());
    }
}
