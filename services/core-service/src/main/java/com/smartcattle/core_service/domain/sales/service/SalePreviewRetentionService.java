package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.sales.repository.SalePreviewRetentionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Slf4j
public class SalePreviewRetentionService {
    private final SalePreviewRetentionRepository queries;

    @Scheduled(fixedDelayString = "${app.sales.preview-retention.scan-delay:PT1H}",
            initialDelayString = "${app.sales.preview-retention.scan-delay:PT1H}")
    @Transactional
    public void reconcileNow() {
        int linkedReceipts = queries.scrubLinkedReceipts();

        int expiredReceipts = queries.scrubExpiredReceipts();

        int purged = queries.purgeTombstones();
        if (linkedReceipts + expiredReceipts + purged > 0) {
            log.info("Sale preview retention pass scrubbed {} linked receipts, scrubbed {} expired receipts, purged {} tombstones",
                    linkedReceipts, expiredReceipts, purged);
        }
    }
}
