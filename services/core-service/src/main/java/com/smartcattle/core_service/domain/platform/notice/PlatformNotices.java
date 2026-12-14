package com.smartcattle.core_service.domain.platform.notice;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.spi.PaymentNotices;
import com.smartcattle.core_service.domain.support.spi.SupportNotices;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The Super Admin bell. Producers (support, payments) call the event methods inside their own transaction, so a
 * notice exists exactly when its occurrence committed. New tickets and payments to reconcile also go to the
 * Super Admin's verified mailbox through the email outbox.
 */
@Service
class PlatformNotices implements SupportNotices, PaymentNotices {
    static final int SNIPPET_MAX = 140;
    private static final int INBOX_LIMIT = 30;

    private final PlatformNoticeRepository notices;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final VerifiedMailboxes mailboxes;
    private final String adminOrigin;

    public PlatformNotices(PlatformNoticeRepository notices, EmailOutboxService outbox, EmailProperties email,
                           VerifiedMailboxes mailboxes,
                           @Value("${app.admin-web-origin:}") String adminWebOrigin,
                           @Value("${app.password-reset.admin-url:}") String adminResetUrl) {
        this.notices = notices;
        this.outbox = outbox;
        this.email = email;
        this.mailboxes = mailboxes;
        this.adminOrigin = adminOrigin(adminWebOrigin, adminResetUrl, email.publicWebOrigin());
    }

    // ---- events (called by producers inside their transaction) ----

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ticketCreated(UUID ticketId, UUID farmId, String title) {
        if (notices.record(PlatformNoticeKind.TICKET_CREATED, ticketId, farmId, details("snippet", snippet(title)))) {
            mail(PlatformNoticeKind.TICKET_CREATED, ticketId, EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE,
                    Map.of("ticketId", ticketId.toString(), "ticketUrl", adminOrigin + "/tickets/" + ticketId));
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ticketReplied(UUID ticketId, UUID farmId, String content) {
        notices.record(PlatformNoticeKind.TICKET_REPLIED, ticketId, farmId, details("snippet", snippet(content)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ticketReopened(UUID ticketId, UUID farmId, String reason) {
        notices.record(PlatformNoticeKind.TICKET_REOPENED, ticketId, farmId, details("snippet", snippet(reason)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ticketAccepted(UUID ticketId, UUID farmId, Integer rating) {
        notices.record(PlatformNoticeKind.TICKET_ACCEPTED, ticketId, farmId, details("rating", rating));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void conversationMessage(UUID conversationId, UUID farmId, String content) {
        notices.record(PlatformNoticeKind.CONVERSATION_MESSAGE, conversationId, farmId,
                details("snippet", snippet(content)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void planApplied(Operation event, UUID settlementId, UUID farmId, String planName, long amount,
                            String currency) {
        PlatformNoticeKind kind = switch (event) {
            case PURCHASE -> PlatformNoticeKind.PLAN_PURCHASED;
            case RENEW -> PlatformNoticeKind.PLAN_RENEWED;
            case CHANGE -> PlatformNoticeKind.PLAN_CHANGED;
        };
        notices.record(kind, settlementId, farmId,
                details("planName", planName, "amount", amount, "currency", currency));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void paymentNeedsReview(UUID paymentEventId, UUID farmId, long amount, String currency) {
        if (notices.record(PlatformNoticeKind.PAYMENT_NEEDS_REVIEW, paymentEventId, farmId,
                details("amount", amount, "currency", currency))) {
            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("amount", Long.toString(amount));
            vars.put("currency", currency == null ? "VND" : currency);
            vars.put("actionUrl", adminOrigin + (farmId == null ? "/users/log" : "/users/farms/" + farmId));
            mail(PlatformNoticeKind.PAYMENT_NEEDS_REVIEW, paymentEventId, EmailTemplate.PLATFORM_PAYMENT_REVIEW, vars);
        }
    }

    // ---- the bell (Super Admin console) ----

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PlatformNoticeView.Inbox inbox() {
        var byGroup = notices.unreadByGroup();
        long unread = byGroup.values().stream().mapToLong(Long::longValue).sum();
        return new PlatformNoticeView.Inbox(notices.recent(INBOX_LIMIT), unread, byGroup);
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public void markRead(UUID id) {
        if (!notices.markRead(id)) throw new AppException(ErrorCode.NOTIFICATION_NOT_FOUND);
    }

    /** Opening a ticket or conversation clears every unread row about it. */
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public int markSubjectRead(UUID subjectId) {
        return notices.markSubjectRead(subjectId);
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public int markAllRead() {
        return notices.markAllRead();
    }

    // ---- helpers ----

    private void mail(PlatformNoticeKind kind, UUID subjectId, EmailTemplate template, Map<String, String> vars) {
        List<UUID> admins = notices.superAdmins();
        for (UUID admin : admins) {
            // SupportTicketEmailPublisher already notifies the configured help desk.
            mailboxes.current(admin)
                    .filter(to -> kind != PlatformNoticeKind.TICKET_CREATED || !to.equalsIgnoreCase(email.supportTo()))
                    .ifPresent(to -> outbox.enqueue(
                            "platform-notice:" + kind.name().toLowerCase(Locale.ROOT) + ":" + subjectId + ":" + admin,
                            new EmailTemplateRequest(template, to, Locale.forLanguageTag(email.defaultLocale()),
                                    vars, Map.of(), null)));
        }
    }

    private static Map<String, Object> details(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i + 1] != null) map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    static String snippet(String text) {
        if (text == null) return null;
        String flat = text.replaceAll("\\s+", " ").strip();
        if (flat.isEmpty()) return null;
        if (flat.codePointCount(0, flat.length()) <= SNIPPET_MAX) return flat;
        return flat.substring(0, flat.offsetByCodePoints(0, SNIPPET_MAX - 1)).stripTrailing() + "…";
    }

    /** Where links in admin emails point: ADMIN_WEB_ORIGIN, else the admin reset link's origin, else the portal. */
    static String adminOrigin(String configured, String adminResetUrl, String publicOrigin) {
        if (configured != null && !configured.isBlank()) return trimSlash(configured.trim());
        if (adminResetUrl != null && !adminResetUrl.isBlank()) {
            try {
                URI uri = URI.create(adminResetUrl.trim());
                if (uri.getScheme() != null && uri.getHost() != null) {
                    return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
                }
            } catch (IllegalArgumentException ignored) {
                // fall through to the portal origin
            }
        }
        return trimSlash(publicOrigin == null ? "" : publicOrigin);
    }

    private static String trimSlash(String origin) {
        return origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }
}
