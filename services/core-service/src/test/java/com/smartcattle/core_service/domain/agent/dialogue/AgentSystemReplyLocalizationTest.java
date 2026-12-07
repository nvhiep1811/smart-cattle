package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceService;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.*;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.service.BusinessReadAuthorization;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentSystemReplyLocalizationTest {
    @Mock TenantAccessPolicy access;
    @Mock AgentConversationRepository conversations;
    @Mock AgentIntentPlanner planner;
    @Mock AgentReadTools tools;
    @Mock SubscriptionFeatureGuard features;
    @Mock AiUsageService usage;
    @Mock AgentMessagePersistence persistence;
    @Mock AgentUsageFailures failures;
    @Mock AgentAdviceService advice;
    @Mock AgentAdviceSourcePolicy adviceSources;
    @Mock AiInvocationCoordinator invocations;
    @Mock FarmCommandGuard commandGuard;
    private final MessageSource messages = bundle();
    private AgentConversationService service;
    private boolean cattleMissing;

    @BeforeEach
    void setupService() {
        BusinessReadProjection projection = result -> result;
        var readPresentation = new AgentReadPresentation(messages, projection);
        var presentation = new AgentConversationPresentation(messages, projection, readPresentation);
        service = new AgentConversationService(
                messages, access, conversations, planner, tools,
                mock(BusinessReadAuthorization.class), features, usage, persistence, failures,
                advice, adviceSources, invocations, commandGuard, mock(FarmSubscriptionAccess.class),
                readPresentation, presentation);
    }

    @AfterEach void clearLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test void englishClarificationIsPersistedInTheSelectedLanguage() {
        assertThat(ask(ReplyKind.CLARIFICATION, "OBJECT", Locale.ENGLISH).content())
                .isEqualTo("Please specify the subject (cattle, schedule or record) so I can help accurately.");
    }

    @Test void englishUnsupportedReplyIsNotVietnamese() {
        assertThat(ask(ReplyKind.UNSUPPORTED, null, Locale.ENGLISH).content())
                .isEqualTo("I cannot handle this request yet. Please use the appropriate feature in the application.");
    }

    @Test void vietnameseReadIntroDoesNotTranslateReturnedBusinessContent() {
        var message = ask(ReplyKind.READ, null, Locale.forLanguageTag("vi"));
        assertThat(message.content()).isEqualTo("Đã tra cứu hồ sơ bò (Cattle 01 - Bò 01). Vui lòng xem chi tiết trả về.");
        assertThat(message.data()).isEqualTo(Map.of("code", "Cattle 01 - Bò 01"));
    }

    @Test void aCattleCodeThatDoesNotExistStaysA404ThatSaysWhatToCheck() {
        cattleMissing = true;
        when(failures.settle(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(1));
        assertThatThrownBy(() -> ask(ReplyKind.READ, null, Locale.forLanguageTag("vi")))
                .isInstanceOfSatisfying(AppException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.getMessage()).startsWith("Không tìm thấy dữ liệu đó trong trang trại này.").contains("BO-001");
                });
    }

    private Message ask(ReplyKind kind, String missing, Locale locale) {
        LocaleContextHolder.setLocale(locale);
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), conversation = UUID.randomUUID();
        var user = new User(); user.setId(actor);
        var membership = new FarmMembership(); membership.setUser(user);
        when(access.require(farm, false)).thenReturn(membership);
        AiAdmissionHandle handle = mock(AiAdmissionHandle.class);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);
        when(conversations.recentUserText(farm, actor, conversation)).thenReturn(List.of());
        when(planner.plan(isNull(), eq("Find cattle"), anyList()))
                .thenReturn(new AgentIntent(kind, kind == ReplyKind.READ ? "cattle.get" : "none", null, null, null, null, null, missing));
        if (kind == ReplyKind.READ && cattleMissing) when(tools.execute(eq(farm), any()))
                .thenThrow(new com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException());
        else if (kind == ReplyKind.READ) when(tools.execute(eq(farm), any())).thenReturn(new BusinessReadOperations.Result(
                "cattle.get", "Cattle record retrieved.", Map.of("code", "Cattle 01 - Bò 01"), List.of()));
        lenient().when(persistence.complete(eq(handle), eq(conversation), eq("Find cattle"), any(), isNull()))
                .thenAnswer(call -> {
                    AgentTurn turn = call.getArgument(3);
                    return new Message(UUID.randomUUID(), "ASSISTANT", turn.reply(), turn.toolName(), turn.data(),
                            turn.kind(), turn.sources(), Instant.now());
                });
        return service.send(farm, conversation, new MessageRequest("Find cattle"), UUID.randomUUID().toString());
    }

    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages"); source.setDefaultEncoding("UTF-8"); source.setFallbackToSystemLocale(false);
        return source;
    }
}
