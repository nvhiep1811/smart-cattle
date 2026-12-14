package com.smartcattle.core_service.domain.platform.notice;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PlatformNoticesTest {
    private final PlatformNoticeRepository repository = mock(PlatformNoticeRepository.class);
    private final VerifiedMailboxes mailboxes = mock(VerifiedMailboxes.class);
    private final EmailOutboxService outbox = mock(EmailOutboxService.class);
    private final EmailProperties email = new EmailProperties("smtp", "from@example.test", "desk@example.test",
            "https://app.example.test", "vi", null);
    private final PlatformNotices notices = new PlatformNotices(repository, outbox, email, mailboxes,
            "", "https://admin.example.test/reset-password");
    private final UUID subject = UUID.randomUUID();
    private final UUID farm = UUID.randomUUID();

    @Test
    void ticketMailSkipsUnverifiedAndAlreadyNotifiedSupportAddresses() {
        var desk = UUID.randomUUID();
        var admin = UUID.randomUUID();
        var other = UUID.randomUUID();
        when(repository.superAdmins()).thenReturn(List.of(desk, admin, other));
        when(mailboxes.current(desk)).thenReturn(Optional.of("DESK@example.test"));
        when(mailboxes.current(admin)).thenReturn(Optional.of("admin@example.test"));
        when(repository.record(PlatformNoticeKind.TICKET_CREATED, subject, farm, Map.of("snippet", "Cần hỗ trợ")))
                .thenReturn(true, false);
        notices.ticketCreated(subject, farm, " Cần   hỗ trợ ");
        notices.ticketCreated(subject, farm, "Cần hỗ trợ");
        var mail = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(anyString(), mail.capture());
        assertThat(mail.getValue().recipient()).isEqualTo("admin@example.test");
        assertThat(mail.getValue().variables()).containsOnlyKeys("ticketUrl", "ticketId")
                .containsEntry("ticketUrl", "https://admin.example.test/tickets/" + subject);
    }

    @Test
    void unmatchedPaymentStillReachesAdminWhenSupportAndAdminShareAnAddress() {
        var admin = UUID.randomUUID();
        when(repository.superAdmins()).thenReturn(List.of(admin));
        when(mailboxes.current(admin)).thenReturn(Optional.of("desk@example.test"));
        when(repository.record(PlatformNoticeKind.PAYMENT_NEEDS_REVIEW, subject, null,
                Map.of("amount", 450000L, "currency", "VND"))).thenReturn(true);
        notices.paymentNeedsReview(subject, null, 450000, "VND");
        var mail = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(eq("platform-notice:payment_needs_review:" + subject + ":" + admin), mail.capture());
        assertThat(mail.getValue().template()).isEqualTo(EmailTemplate.PLATFORM_PAYMENT_REVIEW);
        assertThat(mail.getValue().variables()).containsEntry("actionUrl", "https://admin.example.test/users/log");
    }

    @Test
    void shortensChatWithoutSplittingUnicodeAndAllowsAttachmentOnlyMessages() {
        String prefix = "a".repeat(138);
        String symbol = Character.toString(0x20000);
        notices.conversationMessage(subject, farm, prefix + symbol + "abc");
        verify(repository).record(PlatformNoticeKind.CONVERSATION_MESSAGE, subject, farm,
                Map.of("snippet", prefix + symbol + "…"));
        notices.ticketReplied(subject, farm, null);
        verify(repository).record(PlatformNoticeKind.TICKET_REPLIED, subject, farm, Map.of());
        verifyNoInteractions(mailboxes, outbox);
    }

    @Test
    void onlyAdministratorsCanReadOrMutateTheInboxEvenWhenCallingTheServiceDirectly() {
        var factory = new ProxyFactory(notices);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var secured = (PlatformNotices) factory.getProxy();
        try {
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("owner", null, "ROLE_FARM_OWNER"));
            assertThrows(AccessDeniedException.class, secured::inbox);
            assertThrows(AccessDeniedException.class, () -> secured.markRead(subject));
            assertThrows(AccessDeniedException.class, () -> secured.markSubjectRead(subject));
            assertThrows(AccessDeniedException.class, secured::markAllRead);
            verifyNoInteractions(repository);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("admin", null, "ROLE_SUPER_ADMIN"));
            assertThat(secured.markAllRead()).isZero();
            verify(repository).markAllRead();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void planAndTicketUpdatesStayInTheBellWithoutSendingEmail() {
        var plan = Map.<String, Object>of("planName", "Pro", "amount", 100L, "currency", "VND");
        notices.planApplied(Operation.PURCHASE, subject, farm, "Pro", 100, "VND");
        notices.planApplied(Operation.RENEW, subject, farm, "Pro", 100, "VND");
        notices.planApplied(Operation.CHANGE, subject, farm, "Pro", 100, "VND");
        verify(repository).record(PlatformNoticeKind.PLAN_PURCHASED, subject, farm, plan);
        verify(repository).record(PlatformNoticeKind.PLAN_RENEWED, subject, farm, plan);
        verify(repository).record(PlatformNoticeKind.PLAN_CHANGED, subject, farm, plan);
        notices.ticketReopened(subject, farm, "Need help");
        notices.ticketAccepted(subject, farm, 5);
        verify(repository).record(PlatformNoticeKind.TICKET_REOPENED, subject, farm, Map.of("snippet", "Need help"));
        verify(repository).record(PlatformNoticeKind.TICKET_ACCEPTED, subject, farm, Map.of("rating", 5));
        verifyNoInteractions(mailboxes, outbox);
    }

    @Test
    void totalsCountUnreadRowsAcrossGroupsBeyondTheRecentWindow() {
        when(repository.unreadByGroup()).thenReturn(Map.of(PlatformNoticeKind.Group.TICKETS, 30L,
                PlatformNoticeKind.Group.MESSAGES, 4L, PlatformNoticeKind.Group.BILLING, 1L));
        assertThat(notices.inbox().unread()).isEqualTo(35L);
        verify(repository).recent(30);
        var error = assertThrows(AppException.class, () -> notices.markRead(subject));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.NOTIFICATION_NOT_FOUND);
    }

    @Test
    void consoleReadCommandsAreAdminOnlyAndRateLimitedByActor() {
        var controller = PlatformNoticeController.class;
        assertThat(controller.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('SUPER_ADMIN')");
        for (var method : controller.getDeclaredMethods()) {
            if (method.isAnnotationPresent(PostMapping.class)) {
                assertThat(method.getAnnotation(RateLimit.class)).as(method.getName()).isNotNull();
                assertThat(method.getAnnotation(RateLimit.class).actorScoped()).isTrue();
            }
        }
    }
}
