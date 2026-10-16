package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Closes RESOLVED tickets the member never confirmed; safe with several instances (SKIP LOCKED). */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.support.auto-close.enabled", havingValue = "true", matchIfMissing = true)
public class SupportTicketAutoCloseScheduler {
    static final int BATCH = 100;
    private final SupportTicketWorkflowService workflow;

    @Scheduled(fixedDelayString = "${app.support.auto-close.scan-delay:PT5M}",
            initialDelayString = "${app.support.auto-close.scan-delay:PT5M}")
    public void scan() {
        int total = 0;
        try {
            int closed;
            do {
                closed = workflow.autoCloseBatch(BATCH);
                total += closed;
            } while (closed == BATCH);
        } catch (Exception ex) {
            log.error("Support ticket auto-close failed after {} tickets", total, ex);
        }
        if (total > 0) log.info("Support ticket auto-close: {} tickets closed", total);
    }
}
