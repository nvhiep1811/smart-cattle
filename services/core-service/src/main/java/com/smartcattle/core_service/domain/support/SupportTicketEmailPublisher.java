package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportTicketEmailPublisher {
    private final JdbcTemplate jdbc;
    private final EmailOutboxService outbox;
    private final EmailProperties properties;

    @Transactional(propagation = Propagation.MANDATORY)
    public void created(UUID ticketId) {
        String recipient = creatorEmail(ticketId);
        if (recipient != null) {
            enqueue("support-ticket:" + ticketId + ":receipt", EmailTemplate.SUPPORT_TICKET_RECEIPT,
                    recipient, Map.of("ticketId", ticketId.toString(), "ticketUrl", ticketUrl(ticketId)));
        }
        if (!properties.supportTo().isBlank()) {
            enqueue("support-ticket:" + ticketId + ":platform", EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE,
                    properties.supportTo(), Map.of("ticketId", ticketId.toString(), "ticketUrl", ticketUrl(ticketId)));
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void adminUpdated(UUID ticketId, String eventKey, String status) {
        String recipient = creatorEmail(ticketId);
        if (recipient != null) {
            enqueue("support-ticket:" + ticketId + ":update:" + eventKey, EmailTemplate.SUPPORT_TICKET_UPDATE,
                    recipient, Map.of("ticketId", ticketId.toString(), "status", status,
                            "ticketUrl", ticketUrl(ticketId)));
        }
    }

    private String creatorEmail(UUID ticketId) {
        return jdbc.query("""
                SELECT u.email FROM support_tickets t JOIN users u ON u.id=t.created_by
                WHERE t.id=? AND u.enabled=true AND u.email_verified=true
                """, (rs, row) -> rs.getString(1), ticketId).stream().findFirst().orElse(null);
    }

    private void enqueue(String key, EmailTemplate template, String recipient, Map<String, String> variables) {
        outbox.enqueue(key, new EmailTemplateRequest(template, recipient,
                Locale.forLanguageTag(properties.defaultLocale()), variables, Map.of(), null));
    }

    private String ticketUrl(UUID ticketId) {
        return properties.publicWebOrigin() + "/support-tickets/" + ticketId;
    }
}
