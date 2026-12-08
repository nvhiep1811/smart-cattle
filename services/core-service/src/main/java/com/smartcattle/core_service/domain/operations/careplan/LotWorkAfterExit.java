package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.domain.catalog.spi.LotCompletionEffects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A lot's handed-out work follows its cows. When a sale or an exit takes cows out of a lot: its last cow gone, the
 * lot's work not started yet is called off ("Lô đã hết bò"); some gone, that work is given again for the cows left
 * ("Lô đã bớt bò"). Called off work is never charged late. It runs once the sale is saved, outside its transaction,
 * like any hand-out (each item its own command); a failure is logged and the next hand-out puts it right.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LotWorkAfterExit implements LotCompletionEffects {
    private final PlanHandOutService handOut;

    @Override
    public void completed(UUID farm, UUID lot) {
        cowsLeft(farm, lot, true);
    }

    /** Owner's command only (the hand-out acts as the owner). ended: this exit ended the lot. */
    public void cowsLeft(UUID farm, UUID lot, boolean ended) {
        Runnable work = () -> {
            try {
                if (ended) handOut.dropAll(farm, lot, PlanHandOutService.EMPTIED);
                else handOut.redo(farm, lot, (date, slot) -> true, PlanHandOutService.SHRANK);
            } catch (RuntimeException e) {
                log.warn("Updating a lot's work after its cows left failed", e);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { work.run(); }
        });
    }
}
