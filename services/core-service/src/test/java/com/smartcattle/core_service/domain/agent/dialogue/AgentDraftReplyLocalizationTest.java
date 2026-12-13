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

    @Test void aWorkClarificationAsksOnlyForTheNextMissingDetail() {
        var multiple = AgentActionDraftChoice.MissingField.MULTIPLE;
        var vi = Locale.forLanguageTag("vi");
        String assignment = "Giao việc Tắm bò cho thành viên " + UUID.randomUUID();
        assertThat(draft("Giao việc Tắm bò ngày mai lúc 20:00", multiple, vi, 1).message())
                .contains("cho ai").doesNotContain("hạn chót");
        assertThat(draft(assignment + " vào 2026-12-14 bắt đầu 20:00, mất 30 phút", multiple, vi, 1).message())
                .contains("hạn hoàn thành", "20:30").doesNotContain("cho ai");
        assertThat(draft("Assign " + UUID.randomUUID() + " to check the ditch from 15:00 to 15:30", multiple, Locale.ENGLISH, 1).message())
                .contains("which date").doesNotContain("start time");
    }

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
            UUID farm = UUID.randomUUID(), conversation = UUID.randomUUID();
            // Self drafting is owner-only: a worker is refused before any AI usage is admitted or planned.
            when(proposals.owner(farm)).thenThrow(new AppException(ErrorCode.FORBIDDEN));
            assertThatThrownBy(() -> service.draft(farm, conversation, entry.getKey(), UUID.randomUUID().toString()))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            verifyNoInteractions(usage, planner);
        }
    }

    @Test void aThirdClarificationTellsTheUserHowToLeaveTheLoop() {
        assertThat(draft("Schedule vaccination", AgentActionDraftChoice.MissingField.SCHEDULED_TIME, Locale.forLanguageTag("vi"), 1).message())
                .isEqualTo("Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.");
        assertThat(draft("Schedule vaccination", AgentActionDraftChoice.MissingField.SCHEDULED_TIME, Locale.forLanguageTag("vi"), 2).message())
                .startsWith("Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.")
                .endsWith("Vẫn chưa đúng ý? Bạn nhắn \"thôi\" để dừng bản nháp này, hoặc tạo trực tiếp ở màn hình quản lý.");
        assertThat(draft("Schedule vaccination", AgentActionDraftChoice.MissingField.SCHEDULED_TIME, Locale.ENGLISH, 3).message())
                .contains("Reply \"stop\" to drop this draft");
    }

    private DraftResponse draft(String prompt, AgentActionDraftChoice.MissingField missing, Locale locale) {
        return draft(prompt, missing, locale, 0);
    }

    @Test void aWorkRangeMustNotTurnIntoACareTaskWhenPlannerAsksForTaskContent() {
        String assignment = "Assign thành viên " + UUID.randomUUID() + " to check ditch from 15:00 to 15:30 p.m.";
        var reply = draft("15/12/2026", AgentActionDraftChoice.MissingField.TASK_CONTENT, Locale.ENGLISH, 1, assignment);
        assertThat(reply.message()).contains("deadline", "15:30").doesNotContain("care task");
    }

    private DraftResponse draft(String prompt, AgentActionDraftChoice.MissingField missing, Locale locale, int earlierTurns) {
        return draft(prompt, missing, locale, earlierTurns, null);
    }

    private DraftResponse draft(String prompt, AgentActionDraftChoice.MissingField missing, Locale locale, int earlierTurns,
                                String priorAssignment) {
        LocaleContextHolder.setLocale(locale);
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID();
        when(proposals.owner(farm)).thenReturn(actor);
        when(proposals.actor(farm)).thenReturn(actor);
        when(proposals.isOwner(farm)).thenReturn(true);
        var handle = mock(AiAdmissionHandle.class);
        when(handle.actorId()).thenReturn(actor);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);
        var choice = new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.MISSING_DETAILS, missing);
        if (earlierTurns == 0) {
            when(planner.plan(isNull(), eq(prompt))).thenReturn(choice);
        } else {
            var zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh");
            var now = java.time.LocalDateTime.of(2026, 12, 7, 10, 0);
            var turns = java.util.stream.IntStream.range(0, earlierTurns)
                    .mapToObj(i -> new AgentDraftContext.TurnEntry(priorAssignment == null ? "earlier " + i : priorAssignment,
                            now.minusMinutes(i + 1), zone.getId())).toList();
            var context = new AgentDraftContext(farm, actor, conversation, true, false, now, zone, 1L, earlierTurns, "OPEN",
                    turns, List.of(), prompt, List.of(), List.of(), List.of(), List.of(), List.of());
            when(draftContexts.capture(eq(farm), eq(actor), eq(conversation), anyBoolean(), anyBoolean(), eq(prompt))).thenReturn(context);
            lenient().when(planner.plan(any(), eq(prompt))).thenReturn(choice);
            lenient().when(planner.plan(any(), eq(prompt), any())).thenReturn(choice);
        }
        if (earlierTurns == 0) {
            when(persistence.complete(eq(handle), eq(farm), eq(actor), eq(conversation), eq(prompt), any(), any(), isNull()))
                    .thenAnswer(call -> { DraftDecision decision = call.getArgument(5); return new DraftResponse(decision.kind(), decision.message(), null); });
        } else {
            when(persistence.complete(eq(handle), eq(farm), eq(actor), eq(conversation), eq(prompt), any(), any(), isNull(),
                    any(AgentDraftContext.class)))
                    .thenAnswer(call -> { DraftDecision decision = call.getArgument(5); return new DraftResponse(decision.kind(), decision.message(), null); });
        }
        return service.draft(farm, conversation, prompt, UUID.randomUUID().toString());
    }
    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource(); source.setBasename("messages");
        source.setDefaultEncoding("UTF-8"); source.setFallbackToSystemLocale(false); return source;
    }
}
