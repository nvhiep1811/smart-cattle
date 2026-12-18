package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.Grounding;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.RenderedAdvice;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/** No transaction spans generation; this service neither admits nor dispatches quota operations. */
@Service
@RequiredArgsConstructor
public class AgentAdviceService {
    private final BusinessReadOperations reads;
    private final AgentAdviceGrounding grounding;
    private final AgentAdviceSourcePolicy sources;
    private final AgentAdviceGenerator generator;
    private final AgentAdviceRenderer renderer;

    public Grounding prepare(UUID farm, UUID actor, AgentIntent intent) {
        if (intent == null || intent.kind() != ReplyKind.ADVICE) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        boolean general = "none".equals(intent.toolName());
        sources.requireActor(farm, actor, general ? null : intent.toolName());
        if (general) {
            if (intent.resourceId() != null || intent.cattleCode() != null || intent.search() != null || intent.from() != null || intent.to() != null
                    || intent.unreadOnly() != null || intent.missingField() != null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            return grounding.general();
        }
        AgentIntent read = intent.asRead();
        var query = ToolQueryPolicy.parse(new ReadArguments(read.toolName(), read.resourceId(), read.search(),
                read.from(), read.to(), read.unreadOnly(), read.missingField(), read.cattleCode()));
        // Grounding owns the provider-facing whitelist and needs typed pages/DTOs, not the public READ JSON projection.
        Grounding context = grounding.project(farm, read, reads.read(farm, query), Instant.now());
        // Projected snapshot remains server-owned. Rendering here has no provider call.
        RenderedAdvice snapshot = renderer.fallback(new AdviceRequest("Validate context", "vi", context));
        sources.requireVisible(farm, actor, snapshot.data(), snapshot.sources());
        return context;
    }
    public RenderedAdvice generate(String prompt, String locale, Grounding context) {
        AdviceRequest request = new AdviceRequest(prompt, locale, context);
        try { return renderer.generated(request, generator.generate(request)); }
        catch (AiProviderFailure unavailable) { return renderer.fallback(request,
                unavailable.getErrorCode() == ErrorCode.AI_PROVIDER_RATE_LIMITED); }
    }
    public RenderedAdvice generate(AiInvocationContext invocation, String prompt, String locale, Grounding context) {
        AdviceRequest request = new AdviceRequest(prompt, locale, context);
        try { return renderer.generated(request, generator.generate(invocation, request)); }
        catch (AiProviderFailure unavailable) { return renderer.fallback(request,
                unavailable.getErrorCode() == ErrorCode.AI_PROVIDER_RATE_LIMITED); }
    }

    /** No planner ran: preserve the sole provider call's failure evidence for quota settlement. */
    public RenderedAdvice continueGeneral(AiInvocationContext invocation, String prompt, String locale, Grounding context) {
        if (context.contextStatus() != ContextStatus.GENERAL) throw new AppException(ErrorCode.INVALID_INPUT);
        AdviceRequest request = new AdviceRequest(prompt, locale, context);
        return renderer.generated(request, generator.generate(invocation, request));
    }
}
