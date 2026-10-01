package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class EmailOutboxRepository {
    private final JdbcTemplate jdbc;

    public UUID insert(String idempotencyKey, EmailTemplateRequest request, String plainJson,
                       byte[] encryptedSecrets, Instant now) {
        UUID id = UUID.randomUUID();
        Timestamp expiry = request.expiresAt() == null ? null : Timestamp.from(request.expiresAt());
        int inserted = jdbc.update("""
                INSERT INTO email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables,
                                         secret_payload,status,attempts,next_attempt_at,expires_at,created_at,updated_at)
                VALUES (?,?,?,?,?,?::jsonb,?,'PENDING',0,?,?,?,?)
                ON CONFLICT (idempotency_key) DO NOTHING
                """, id, idempotencyKey, request.recipient(), request.template().name(),
                request.locale().toLanguageTag(), plainJson, encryptedSecrets, Timestamp.from(now), expiry,
                Timestamp.from(now), Timestamp.from(now));
        if (inserted == 1) return id;
        return jdbc.query("""
                SELECT id, recipient=? AS same_recipient, template_id=? AS same_template,
                       locale=? AS same_locale, plain_variables=?::jsonb AS same_plain,
                       expires_at IS NOT DISTINCT FROM ?::timestamptz AS same_expiry
                FROM email_outbox WHERE idempotency_key=?
                """, (rs, row) -> {
            if (!rs.getBoolean("same_recipient") || !rs.getBoolean("same_template")
                    || !rs.getBoolean("same_locale") || !rs.getBoolean("same_plain")
                    || !rs.getBoolean("same_expiry")) {
                throw new IllegalStateException("Email idempotency key reused for another message");
            }
            return rs.getObject("id", UUID.class);
        }, request.recipient(), request.template().name(), request.locale().toLanguageTag(), plainJson,
                expiry, idempotencyKey).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Email idempotency conflict not visible"));
    }

    public boolean cancel(String idempotencyKey, Instant now) {
        return jdbc.update("""
                UPDATE email_outbox SET status='CANCELED',secret_payload=NULL,lease_token=NULL,leased_until=NULL,
                                        updated_at=?
                WHERE idempotency_key=? AND status IN ('PENDING','SENDING')
                """, Timestamp.from(now), idempotencyKey) == 1;
    }
}
