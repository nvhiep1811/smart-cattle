package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.domain.cattle.repository.CommandReceiptRetentionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bounded payload erasure, never deletion of deduplication identities. */
@Service
@RequiredArgsConstructor
public class CommandReceiptRetentionService {
    private final CommandReceiptRetentionRepository queries;

    @Scheduled(fixedDelayString = "${app.receipts.retention.scan-delay:PT1H}",
            initialDelayString = "${app.receipts.retention.scan-delay:PT1H}")
    @Transactional
    public int purgeExpired() {
        return queries.redactExpired();
    }
}
