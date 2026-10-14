package com.smartcattle.core_service.integration.ai.gateway;

import java.util.function.Function;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Inference only. Domain validation and writes remain outside this boundary. */
public interface AiGateway {
    <T> T generate(GenerationRequest request, Function<GenerationOutput, T> decode);
}
