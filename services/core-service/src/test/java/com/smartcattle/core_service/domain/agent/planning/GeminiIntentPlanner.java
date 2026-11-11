package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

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
import static com.smartcattle.core_service.domain.agent.planning.AgentModelPrompts.Intent.*;

// Historical transport characterization fixture; never component-scanned.
public class GeminiIntentPlanner implements AgentIntentPlanner, AutoCloseable {
    // Shared provider-neutral prompts; domain validators remain unchanged.

    private final ObjectMapper json;
    private final GeminiIntentDecoder decoder;
    private final GeminiTransport transport;
    private final boolean ownsTransport;

    @Autowired
    public GeminiIntentPlanner(ObjectMapper json, GeminiIntentDecoder decoder, GeminiTransport transport) {
        this(json, decoder, transport, false);
    }

    public GeminiIntentPlanner(ObjectMapper json, GeminiIntentDecoder decoder,
                               String apiKey, String model) {
        this(json, decoder, GeminiTransport.create(apiKey, model, Duration.ofSeconds(3), Duration.ofSeconds(10), 8), true);
    }

    GeminiIntentPlanner(ObjectMapper json, GeminiIntentDecoder decoder, String apiKey,
                        String model, HttpClient http, URI endpoint) {
        this(json, decoder, new GeminiTransport(http, endpoint, apiKey, model, Duration.ofSeconds(10), 8, false), true);
    }

    private GeminiIntentPlanner(ObjectMapper json, GeminiIntentDecoder decoder, GeminiTransport transport,
                                boolean ownsTransport) {
        this.json = json;
        this.decoder = decoder;
        this.transport = transport;
        this.ownsTransport = ownsTransport;
    }

    @Override
    public AgentIntent plan(String userMessage) {
        return plan(userMessage, List.of());
    }

    @Override
    public AgentIntent plan(String userMessage, List<String> priorUserMessages) {
        if (userMessage == null || userMessage.isBlank() || userMessage.length() > 2000) {
            throw new AiProviderFailure(ErrorCode.INVALID_INPUT, "Invalid agent message",
                    AiFailureEvidence.NO_DISPATCH);
        }
        if (!transport.isConfigured()) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner is not configured",
                    AiFailureEvidence.NO_DISPATCH);
        }
        return transport.generate(payload(withHistory(userMessage, priorUserMessages)), 65536, response -> {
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

    static String withHistory(String current, List<String> history) {
        return AgentModelPrompts.withHistory(current, history);
    }

    private String payload(String userMessage) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", INSTRUCTION))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userMessage)))),
                "generationConfig", Map.of("responseFormat", Map.of("text", Map.of(
                        "mimeType", "APPLICATION_JSON", "schema", RESPONSE_SCHEMA)),
                        "temperature", 0.1, "maxOutputTokens", 2048,
                        "thinkingConfig", Map.of("thinkingLevel", "LOW")));
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Cannot encode agent request",
                    AiFailureEvidence.NO_DISPATCH);
        }
    }
}
