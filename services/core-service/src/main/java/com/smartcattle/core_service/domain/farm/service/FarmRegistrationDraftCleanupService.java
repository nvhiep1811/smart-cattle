package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.farm.repository.FarmRegistrationDraftRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class FarmRegistrationDraftCleanupService {
    private final FarmRegistrationDraftRepository drafts;
    private final EmailOutboxService outbox;

    @Scheduled(fixedDelayString = "${app.email.registration-cleanup-delay:PT1H}")
    @Transactional
    public void cleanup() {
        for (FarmRegistrationDraftRepository.Draft draft : drafts.lockExpired(Instant.now(), 100)) {
            outbox.cancel(draft.emailKey());
            drafts.delete(draft.id());
        }
    }
}
