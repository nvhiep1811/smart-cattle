package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailOutboxClaimService {
    private final JdbcTemplate jdbc;
    private final EmailProperties properties;

    /**
     * Claim just in time; the worker controls the delivery budget. Terminal cleanup
     * belongs to the independent bounded maintenance job, never to this hot path.
     */
    @Transactional
    public List<ClaimedEmail> claimBatch(Instant now) {
        Timestamp timestamp = Timestamp.from(now);
        List<ClaimedEmail> candidates = jdbc.query("""
                SELECT id,recipient,template_id,locale,plain_variables::text AS plain_json,
                       secret_payload,expires_at,attempts
                FROM email_outbox
                WHERE ((status='PENDING' AND next_attempt_at<=?)
                       OR (status='SENDING' AND leased_until<=?))
                  AND (expires_at IS NULL OR expires_at>?) AND attempts<?
                ORDER BY next_attempt_at,id
                LIMIT ? FOR UPDATE SKIP LOCKED
                """, (rs, row) -> {
            Timestamp expiry = rs.getTimestamp("expires_at");
            return new ClaimedEmail(rs.getObject("id", UUID.class), null, rs.getString("recipient"),
                    EmailTemplate.valueOf(rs.getString("template_id")), Locale.forLanguageTag(rs.getString("locale")),
                    rs.getString("plain_json"), rs.getBytes("secret_payload"),
                    expiry == null ? null : expiry.toInstant(), rs.getInt("attempts") + 1);
        }, timestamp, timestamp, timestamp, properties.outbox().maxAttempts(), 1);
        List<ClaimedEmail> claimed = new ArrayList<>(candidates.size());
        for (ClaimedEmail candidate : candidates) {
            UUID leaseToken = UUID.randomUUID();
            int updated = jdbc.update("""
                    UPDATE email_outbox
                    SET status='SENDING',lease_token=?,leased_until=?,attempts=attempts+1,updated_at=?
                    WHERE id=?
                    """, leaseToken, Timestamp.from(now.plus(properties.outbox().leaseDuration())), timestamp,
                    candidate.id());
            if (updated != 1) throw new IllegalStateException("Email claim lost its locked row");
            claimed.add(new ClaimedEmail(candidate.id(), leaseToken, candidate.recipient(), candidate.template(),
                    candidate.locale(), candidate.plainVariablesJson(), candidate.secretPayload(),
                    candidate.expiresAt(), candidate.attempts()));
        }
        return List.copyOf(claimed);
    }

    public record ClaimedEmail(UUID id, UUID leaseToken, String recipient, EmailTemplate template,
                               Locale locale, String plainVariablesJson, byte[] secretPayload,
                               Instant expiresAt, int attempts) {
        @Override
        public String toString() {
            return "ClaimedEmail[id=" + id + ", redacted]";
        }
    }
}
