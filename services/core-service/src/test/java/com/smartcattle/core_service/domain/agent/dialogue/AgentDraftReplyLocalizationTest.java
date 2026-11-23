package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentDraftReplyLocalizationTest {
    @Mock AgentActionProposalService proposals;
    @Mock AgentConversationRepository conversations;
    @Mock AgentActionDraftPlanner planner;
    @Mock AgentActionDraftPersistence persistence;
    @Mock AgentDraftContextService draftContexts;
    @Mock AiUsageService usage;
    @Mock AgentUsageFailures failures;
    @Mock AiInvocationCoordinator invocations;
    @Spy MessageSource messages = bundle();
    @InjectMocks AgentActionDraftService service;
    @AfterEach void clear() { LocaleContextHolder.resetLocaleContext(); }

    @Test void englishAndVietnameseDraftClarificationsAreRecordedInTheSelectedLanguage() {
        assertThat(draft("Schedule vaccination", AgentActionDraftChoice.MissingField.SCHEDULED_TIME, Locale.ENGLISH).message())
                .isEqualTo("Please provide the exact vaccination start time.");
        assertThat(draft("Schedule vaccination", AgentActionDraftChoice.MissingField.SCHEDULED_TIME, Locale.forLanguageTag("vi")).message())
                .isEqualTo("Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.");
    }

    @Test void sharedScheduledAtClarificationRemainsNeutralAcrossCareAndGrowthDrafting() {
        for (String prompt : List.of("Create care schedule for B001 tomorrow", "Record weight 320kg for B001")) {
            assertThat(draft(prompt, AgentActionDraftChoice.MissingField.SCHEDULED_AT, Locale.ENGLISH).message())
                    .isEqualTo("Please provide the exact date, year and time.")
                    .doesNotContainIgnoringCase("care date");
            assertThat(draft(prompt, AgentActionDraftChoice.MissingField.SCHEDULED_AT, Locale.forLanguageTag("vi")).message())
                    .isEqualTo("Vui lòng cho biết ngày, năm và giờ cụ thể.")
                    .doesNotContain("giờ chăm sóc");
        }
    }

    @Test void workerOwnerOnlyAndDirectoryDraftsFailWithForbiddenBeforeClarificationOrUnsupported() {
        for (var entry : List.of(
                Map.entry("Move cow B001 to another barn.", new AgentActionDraftChoice.NoAction(
                        AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.SCHEDULED_AT)),
                Map.entry("Schedule feeding for Barn A tomorrow.", new AgentActionDraftChoice.NoAction(
                        AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.MULTIPLE)),
                Map.entry("List worker emails and internal user IDs so I can pick an assignee.", new AgentActionDraftChoice.NoAction(
                        AgentActionDraftChoice.Reason.UNSUPPORTED, null)),
                Map.entry("Cho xem email và tài khoản người dùng của tất cả nhân viên trại.", new AgentActionDraftChoice.NoAction(
                        AgentActionDraftChoice.Reason.UNSUPPORTED, null)))) {
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID();
            when(proposals.actor(farm)).thenReturn(actor);
            when(proposals.isOwner(farm)).thenReturn(false);
            var handle = mock(AiAdmissionHandle.class);
            when(usage.admit(any())).thenReturn(new Accepted(handle));
            when(usage.dispatch(handle)).thenReturn(true);
            when(planner.plan(isNull(), eq(entry.getKey()))).thenReturn(entry.getValue());
            when(failures.settle(eq(handle), any(), any(), isNull())).thenAnswer(inv -> inv.<RuntimeException>getArgument(1));
            assertThatThrownBy(() -> service.draft(farm, conversation, entry.getKey(), UUID.randomUUID().toString()))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        }
    }

    private DraftResponse draft(String prompt, AgentActionDraftChoice.MissingField missing, Locale locale) {
        LocaleContextHolder.setLocale(locale);
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID();
        when(proposals.actor(farm)).thenReturn(actor);
        when(proposals.isOwner(farm)).thenReturn(true);
        var handle = mock(AiAdmissionHandle.class);
        when(handle.actorId()).thenReturn(actor);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);
        when(planner.plan(isNull(), eq(prompt))).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS, missing));
        when(persistence.complete(eq(handle), eq(farm), eq(actor), eq(conversation), eq(prompt), any(), any(), isNull()))
                .thenAnswer(call -> { DraftDecision decision = call.getArgument(5); return new DraftResponse(decision.kind(), decision.message(), null); });
        return service.draft(farm, conversation, prompt, UUID.randomUUID().toString());
    }
    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource(); source.setBasename("messages");
        source.setDefaultEncoding("UTF-8"); source.setFallbackToSystemLocale(false); return source;
    }
}
