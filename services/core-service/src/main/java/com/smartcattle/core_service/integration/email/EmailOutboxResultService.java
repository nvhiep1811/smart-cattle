package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailOutboxResultService {
    private final JdbcTemplate jdbc;
    private final EmailProperties properties;

    @Transactional
    public boolean markSent(UUID id, UUID leaseToken, Instant now) {
        return jdbc.update("""
                UPDATE email_outbox
                SET status='SENT',sent_at=?,updated_at=?,secret_payload=NULL,
                    lease_token=NULL,leased_until=NULL,error_code=NULL
                WHERE id=? AND status='SENDING' AND lease_token=?
                  AND (expires_at IS NULL OR expires_at>?)
                """, Timestamp.from(now), Timestamp.from(now), id, leaseToken, Timestamp.from(now)) == 1;
    }

    @Transactional
    public boolean markFailed(UUID id, UUID leaseToken, Instant now, String code) {
        Attempt attempt = jdbc.query("""
                SELECT attempts,expires_at FROM email_outbox
                WHERE id=? AND status='SENDING' AND lease_token=? FOR UPDATE
                """, (rs, row) -> {
            Timestamp expiry = rs.getTimestamp("expires_at");
            return new Attempt(rs.getInt("attempts"), expiry == null ? null : expiry.toInstant());
        }, id, leaseToken).stream().findFirst().orElse(null);
        if (attempt == null) return false;
        boolean expired = attempt.expiresAt() != null && !attempt.expiresAt().isAfter(now);
        boolean dead = expired || "EMAIL_PAYLOAD_INVALID".equals(code)
                || attempt.count() >= properties.outbox().maxAttempts();
        long multiplier = 1L << Math.min(16, Math.max(0, attempt.count() - 1));
        long delaySeconds = Math.min(3600, properties.outbox().retryBaseDelay().toSeconds() * multiplier);
        String safeCode = switch (code) {
            case "EMAIL_PROVIDER_UNAVAILABLE", "EMAIL_PAYLOAD_INVALID", "EMAIL_DELIVERY_FAILED" -> code;
            default -> "EMAIL_DELIVERY_FAILED";
        };
        if (expired) safeCode = "EMAIL_EXPIRED";
        return jdbc.update("""
                UPDATE email_outbox
                SET status=?,next_attempt_at=?,updated_at=?,lease_token=NULL,leased_until=NULL,
                    secret_payload=CASE WHEN ? THEN NULL ELSE secret_payload END,error_code=?
                WHERE id=? AND status='SENDING' AND lease_token=?
                """, dead ? "DEAD" : "PENDING", Timestamp.from(now.plusSeconds(delaySeconds)),
                Timestamp.from(now), dead, safeCode, id, leaseToken) == 1;
    }

    private record Attempt(int count, Instant expiresAt) {
    }
}
