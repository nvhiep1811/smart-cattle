package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gemini.GeminiTransport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static com.smartcattle.core_service.domain.agent.planning.AgentModelPrompts.Advice.*;

// Historical transport characterization fixture; never component-scanned.
public class GeminiAdviceGenerator implements AgentAdviceGenerator, AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    // Shared provider-neutral prompts; domain validators remain unchanged.
    private final AgentAdviceGrounding projection;
    private final GeminiAdviceDecoder decoder;
    private final GeminiTransport transport;
    private final boolean ownsTransport;

    @Autowired
    public GeminiAdviceGenerator(AgentAdviceGrounding projection, GeminiAdviceDecoder decoder, GeminiTransport transport) {
        this(projection, decoder, transport, false);
    }

    public GeminiAdviceGenerator(AgentAdviceGrounding projection, GeminiAdviceDecoder decoder,
            String apiKey, String model) {
        this(projection, decoder, GeminiTransport.create(apiKey, model, Duration.ofSeconds(3), Duration.ofSeconds(10), 8), true);
    }
    GeminiAdviceGenerator(AgentAdviceGrounding projection, GeminiAdviceDecoder decoder, String apiKey, String model, HttpClient http, URI endpoint) {
        this(projection, decoder, new GeminiTransport(http, endpoint, apiKey, model, Duration.ofSeconds(10), 8, true), true);
    }

    private GeminiAdviceGenerator(AgentAdviceGrounding projection, GeminiAdviceDecoder decoder, GeminiTransport transport,
                                  boolean ownsTransport) {
        this.projection = projection; this.decoder = decoder; this.transport = transport; this.ownsTransport = ownsTransport;
    }

    @Override
    public GeneratedAdvice generate(AdviceRequest request) {
        if (request == null || !transport.isConfigured())
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Advice generator is not configured", AiFailureEvidence.NO_DISPATCH);
        var shared = AgentModelPrompts.advice(request, projection);
        var grounding = request.grounding();
        String payload = JSON.writeValueAsString(Map.of("systemInstruction", Map.of("parts", List.of(Map.of("text", shared.system()))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", shared.user())))),
                "generationConfig", Map.of("responseFormat", Map.of("text", Map.of("mimeType", "APPLICATION_JSON", "schema", JSON.readTree(shared.outputSchema()))),
                        "temperature", 0.1, "maxOutputTokens", 2048, "thinkingConfig", Map.of("thinkingLevel", "LOW"))));
        return transport.generate(payload, 65536, response -> {
            try { return decoder.decode(response, grounding); }
            catch (AppException error) { throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "No safe generated advice", AiFailureEvidence.COMPLETE_NO_RESULT); }
        });
    }

    @Override @PreDestroy
    public void close() { if (ownsTransport) transport.close(); }
}
