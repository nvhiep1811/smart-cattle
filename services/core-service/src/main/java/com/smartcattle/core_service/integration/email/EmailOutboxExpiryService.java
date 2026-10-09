package com.smartcattle.core_service.integration.email;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Expiry and secret erasure must not depend on SMTP availability. */
@Service
@RequiredArgsConstructor
public class EmailOutboxExpiryService {
    private final JdbcTemplate jdbc;

    @Scheduled(fixedDelayString = "${app.email.outbox.expiry-scan-delay:PT5M}")
    @Transactional
    public void purgeExpired() {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                WITH targets AS (
                    SELECT id FROM email_outbox
                    WHERE status IN ('PENDING','SENDING') AND expires_at IS NOT NULL AND expires_at<=?
                    ORDER BY expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE email_outbox e SET status='DEAD',secret_payload=NULL,lease_token=NULL,
                    leased_until=NULL,error_code='EMAIL_EXPIRED',updated_at=?
                FROM targets t WHERE e.id=t.id
                """, now, now);
        jdbc.update("""
                WITH targets AS (
                    SELECT id FROM email_outbox
                    WHERE status IN ('SENT','DEAD','CANCELED') AND payload_redacted_at IS NULL
                        AND updated_at < ?::timestamptz - INTERVAL '30 days'
                    ORDER BY updated_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE email_outbox e SET recipient='',plain_variables='{}'::jsonb,
                    secret_payload=NULL,payload_redacted_at=?
                FROM targets t WHERE e.id=t.id
                """, now, now);
    }
}
