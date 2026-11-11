package com.smartcattle.core_service.domain.agent.planning;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiTransport;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static com.smartcattle.core_service.domain.agent.planning.AgentModelPrompts.Draft.*;

// Historical transport characterization fixture; never component-scanned.
public class GeminiActionDraftPlanner implements AgentActionDraftPlanner, AutoCloseable {
    // Shared provider-neutral prompts; domain validators remain unchanged.

    private final ObjectMapper json;
    private final GeminiActionDraftDecoder decoder;
    private final GeminiTransport transport;
    private final boolean ownsTransport;

    @Autowired
    public GeminiActionDraftPlanner(ObjectMapper json, GeminiActionDraftDecoder decoder, GeminiTransport transport) {
        this(json, decoder, transport, false);
    }

    public GeminiActionDraftPlanner(ObjectMapper json, GeminiActionDraftDecoder decoder,
                                    String apiKey, String model) {
        this(json, decoder, GeminiTransport.create(apiKey, model, Duration.ofSeconds(3), Duration.ofSeconds(10), 8), true);
    }

    GeminiActionDraftPlanner(ObjectMapper json, GeminiActionDraftDecoder decoder, String apiKey,
                             String model, HttpClient http, URI endpoint) {
        this(json, decoder, new GeminiTransport(http, endpoint, apiKey, model, Duration.ofSeconds(10), 8, false), true);
    }

    private GeminiActionDraftPlanner(ObjectMapper json, GeminiActionDraftDecoder decoder, GeminiTransport transport,
                                     boolean ownsTransport) {
        this.json = json;
        this.decoder = decoder;
        this.transport = transport;
        this.ownsTransport = ownsTransport;
    }

    @Override
    public AgentActionDraftChoice plan(String content) {
        if (content == null || content.isBlank() || content.length() > 2000 || content.indexOf('\0') >= 0) {
            throw new AiProviderFailure(ErrorCode.INVALID_INPUT, "Invalid agent message",
                    AiFailureEvidence.NO_DISPATCH);
        }
        if (!transport.isConfigured()) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner is not configured",
                    AiFailureEvidence.NO_DISPATCH);
        }
        return transport.generate(payload(content), 32768, response -> {
            try {
                return decoder.decode(response);
            } catch (AppException exception) {
                throw new AiProviderFailure(exception.getErrorCode(), exception.getMessage(),
                        AiFailureEvidence.COMPLETE_NO_RESULT);
            }
        });
    }

    @Override @PreDestroy
    public void close() { if (ownsTransport) transport.close(); }

    private String payload(String content) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", content)))),
                "tools", List.of(Map.of("functionDeclarations", AgentModelPrompts.actionDeclarations())),
                "toolConfig", Map.of("functionCallingConfig", Map.of("mode", "ANY")),
                "generationConfig", Map.of("temperature", 0.1, "maxOutputTokens", 2048,
                        "thinkingConfig", Map.of("thinkingLevel", "LOW")));
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Cannot encode agent request",
                    AiFailureEvidence.NO_DISPATCH);
        }
    }
}
