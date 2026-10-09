package com.smartcattle.core_service.domain.sales;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Slf4j
public class SalePreviewRetentionService {
    private final JdbcTemplate jdbc;

    @Scheduled(fixedDelayString = "${app.sales.preview-retention.scan-delay:PT1H}",
            initialDelayString = "${app.sales.preview-retention.scan-delay:PT1H}")
    @Transactional
    public void reconcileNow() {
        int linkedReceipts = jdbc.update("""
                WITH targets AS (
                    SELECT id,farm_id,created_by FROM sale_previews
                    WHERE sale_transaction_id IS NOT NULL AND payload IS NOT NULL
                    ORDER BY created_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                ), scrubbed AS (
                    UPDATE sale_previews p SET payload=NULL,tombstone_expires_at=NULL
                    FROM targets t WHERE p.id=t.id
                    RETURNING p.id,p.farm_id,p.created_by
                )
                UPDATE cattle_command_receipts r SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP
                FROM scrubbed s
                WHERE r.farm_id=s.farm_id AND r.user_id=s.created_by AND r.method='POST'
                  AND r.route='/sale-transactions/preview' AND r.response->>'id'=s.id::text
                """);

        int expiredReceipts = jdbc.update("""
                WITH targets AS (
                    SELECT id,farm_id,created_by FROM sale_previews
                    WHERE sale_transaction_id IS NULL AND payload IS NOT NULL AND expires_at<=clock_timestamp()
                    ORDER BY expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                ), scrubbed AS (
                    UPDATE sale_previews p
                    SET payload=NULL,tombstone_expires_at=clock_timestamp()+interval '30 days'
                    FROM targets t WHERE p.id=t.id
                    RETURNING p.id,p.farm_id,p.created_by
                )
                UPDATE cattle_command_receipts r SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP FROM scrubbed s
                WHERE r.farm_id=s.farm_id AND r.user_id=s.created_by AND r.method='POST'
                  AND r.route='/sale-transactions/preview' AND r.response->>'id'=s.id::text
                """);

        int purged = jdbc.update("""
                WITH targets AS (
                    SELECT id FROM sale_previews
                    WHERE sale_transaction_id IS NULL AND payload IS NULL
                      AND tombstone_expires_at<=clock_timestamp()
                    ORDER BY tombstone_expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                DELETE FROM sale_previews p USING targets t WHERE p.id=t.id
                """);
        if (linkedReceipts + expiredReceipts + purged > 0) {
            log.info("Sale preview retention pass scrubbed {} linked receipts, scrubbed {} expired receipts, purged {} tombstones",
                    linkedReceipts, expiredReceipts, purged);
        }
    }
}
