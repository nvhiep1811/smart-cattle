package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentDraftReplyLocalizationTest {
    @Mock AgentActionProposalService proposals;
    @Mock AgentConversationRepository conversations;
    @Mock AgentActionDraftPlanner planner;
    @Mock AgentActionDraftPersistence persistence;
    @Mock AiUsageService usage;
    @Mock AiInvocationCoordinator invocations;
    @Spy MessageSource messages = bundle();
    @InjectMocks AgentActionDraftService service;
    @AfterEach void clear() { LocaleContextHolder.resetLocaleContext(); }

    @Test void englishAndVietnameseDraftClarificationsAreRecordedInTheSelectedLanguage() {
        assertThat(draft(Locale.ENGLISH).message()).isEqualTo("Please provide the exact vaccination start time.");
        assertThat(draft(Locale.forLanguageTag("vi")).message()).isEqualTo("Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.");
    }

    private DraftResponse draft(Locale locale) {
        LocaleContextHolder.setLocale(locale);
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID();
        when(proposals.actor(farm)).thenReturn(actor);
        var handle = mock(AiAdmissionHandle.class);
        when(handle.actorId()).thenReturn(actor);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);
        when(planner.plan(isNull(), eq("Schedule vaccination"))).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.SCHEDULED_TIME));
        when(persistence.complete(eq(handle), eq(farm), eq(actor), eq(conversation), eq("Schedule vaccination"), any(), any(), isNull()))
                .thenAnswer(call -> { DraftDecision decision = call.getArgument(5); return new DraftResponse(decision.kind(), decision.message(), null); });
        return service.draft(farm, conversation, "Schedule vaccination", UUID.randomUUID().toString());
    }
    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource(); source.setBasename("messages");
        source.setDefaultEncoding("UTF-8"); source.setFallbackToSystemLocale(false); return source;
    }
}
