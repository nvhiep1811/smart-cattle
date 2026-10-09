package com.smartcattle.core_service.domain.cattle.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bounded payload erasure, never deletion of deduplication identities. */
@Service
@RequiredArgsConstructor
public class CommandReceiptRetentionService {
    private final JdbcTemplate jdbc;

    @Scheduled(fixedDelayString = "${app.receipts.retention.scan-delay:PT1H}",
            initialDelayString = "${app.receipts.retention.scan-delay:PT1H}")
    @Transactional
    public int purgeExpired() {
        return jdbc.update("""
                WITH targets AS (
                    SELECT farm_id,user_id,method,route,command_key FROM cattle_command_receipts
                    WHERE response_redacted_at IS NULL AND created_at<=CURRENT_TIMESTAMP-INTERVAL '90 days'
                    ORDER BY created_at,farm_id,user_id,method,route,command_key
                    LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE cattle_command_receipts r SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP
                FROM targets t WHERE r.farm_id=t.farm_id AND r.user_id=t.user_id
                    AND r.method=t.method AND r.route=t.route AND r.command_key=t.command_key
                """);
    }
}
