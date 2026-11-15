package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.GlobalExceptionHandler;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceRenderer;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceService;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.Grounding;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredConversation;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.service.BusinessReadAuthorization;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AgentConversationLocaleMvcTest {
    @Test
    void conversationGetMessagesAndSendUseNegotiatedLocaleAndExplicitAdvicePrecedence() throws Exception {
        MessageSource messages = bundle();
        UUID farmId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();

        TenantAccessPolicy access = mock(TenantAccessPolicy.class);
        FarmMembership member = mock(FarmMembership.class);
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(member.getUser()).thenReturn(user);
        when(access.require(farmId, false)).thenReturn(member);

        AgentConversationRepository conversations = mock(AgentConversationRepository.class);
        Conversation emptyConv = new Conversation(convId, farmId, Instant.EPOCH, Instant.EPOCH, List.of(), null);
        when(conversations.getStored(farmId, userId, convId)).thenReturn(new StoredConversation(emptyConv, List.of()));
        when(conversations.listStoredMessages(eq(farmId), eq(userId), eq(convId), anyInt(), anyLong())).thenReturn(List.of());
        when(conversations.countMessages(farmId, userId, convId)).thenReturn(0L);

        AgentIntentPlanner planner = mock(AgentIntentPlanner.class);
        when(planner.plan(any(), anyString(), any())).thenReturn(new AgentIntent(
                ReplyKind.ADVICE, "none", null, null, null, null, null, null));

        AiUsageService usage = mock(AiUsageService.class);
        AiAdmissionHandle handle = mock(AiAdmissionHandle.class);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);

        AiInvocationCoordinator invocations = mock(AiInvocationCoordinator.class);
        when(invocations.begin(farmId, userId)).thenReturn(
                new AiInvocationContext(farmId, userId, 0L, FarmRole.FARM_OWNER, Mode.PLATFORM, 0L, false, Map.of()));

        AgentAdviceService advice = mock(AgentAdviceService.class);
        Grounding general = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false,
                List.of("REFERENCE_ONLY"), Set.of());
        when(advice.prepare(eq(farmId), eq(userId), any())).thenReturn(general);
        when(advice.generate(any(), anyString(), anyString(), eq(general))).thenAnswer(call -> {
            String lang = call.getArgument(2, String.class);
            var renderer = new AgentAdviceRenderer(messages);
            return renderer.fallback(new AdviceRequest("Ask", lang, general));
        });

        AgentMessagePersistence persistence = mock(AgentMessagePersistence.class);
        when(persistence.complete(eq(handle), eq(convId), anyString(), any(), any())).thenAnswer(call -> {
            var turn = call.getArgument(3, AgentTurn.class);
            return new Message(UUID.randomUUID(), "ASSISTANT", turn.reply(), turn.toolName(),
                    turn.data(), turn.kind(), turn.sources(), Instant.EPOCH);
        });

        BusinessReadProjection projection = result -> result;
        var readPresentation = new AgentReadPresentation(messages, projection);
        var presentation = new AgentConversationPresentation(messages, projection, readPresentation);
        var service = new AgentConversationService(
                messages, access, conversations, planner, mock(AgentReadTools.class),
                mock(BusinessReadAuthorization.class), mock(SubscriptionFeatureGuard.class), usage,
                persistence, mock(AgentUsageFailures.class), advice, mock(AgentAdviceSourcePolicy.class),
                invocations, mock(FarmCommandGuard.class), mock(FarmSubscriptionAccess.class),
                readPresentation, presentation);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AgentConversationController(service, presentation))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/agent/conversations/{id}", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Accept-Language", "fr, vi-VN;q=0.8"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Cuộc trò chuyện"));

        mvc.perform(get("/agent/conversations/{id}", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Accept-Language", "fr-FR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Conversation"));

        mvc.perform(get("/agent/conversations/{id}/messages", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Accept-Language", "vi;q=0, en-US;q=0.9"))
                .andExpect(status().isOk());

        mvc.perform(post("/agent/conversations/{id}/messages", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Accept-Language", "fr, vi-VN;q=0.8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Tư vấn\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.data.locale").value("vi"));

        mvc.perform(post("/agent/conversations/{id}/messages", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Accept-Language", "vi-VN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ask\",\"locale\":\"en-US\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.data.locale").value("en"));

        mvc.perform(post("/agent/conversations/{id}/messages", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Accept-Language", "vi-VN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ask\",\"locale\":\"fr-CA\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.data.locale").value("en"));

        mvc.perform(post("/agent/conversations/{id}/messages", convId)
                        .header("X-Farm-Id", farmId)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Accept-Language", "vi-VN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Ask\",\"locale\":\"bad locale!\"}"))
                .andExpect(status().isBadRequest());
    }

    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }
}
