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
                UPDATE email_outbox SET status='DEAD',secret_payload=NULL,lease_token=NULL,
                    leased_until=NULL,error_code='EMAIL_EXPIRED',updated_at=?
                WHERE status IN ('PENDING','SENDING') AND expires_at IS NOT NULL AND expires_at<=?
                """, now, now);
    }
}
