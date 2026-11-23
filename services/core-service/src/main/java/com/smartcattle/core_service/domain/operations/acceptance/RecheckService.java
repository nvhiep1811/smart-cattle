package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The re-check the owner's doubt hands out (design: khẩn cấp và điểm nhân viên, mục 4.5): "Kiểm tra lại · SC-26003",
 * urgent, due within two hours, given to a keeper of the cow's lot other than the worker checked, else an owner. It is
 * handed out once the owner's decision is saved, each try in its own transaction, so a person busy at that time is
 * tried in the next quarter hour, then the next person, and a full day never undoes the decision.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class RecheckService {
    static final int DUE_HOURS = 2;
    private static final int MINUTES = 15, SLOTS = 8;
    private final WorkTaskLifecycleService work;
    private final AcceptanceRepository repo;
    private final ReadingsRepository readings;
    private final OperationsClock clock;
    private final PlatformTransactionManager transactions;

    /** Hands the re-check of the work out after the current transaction commits (at once when there is none). */
    void handOutAfterCommit(UUID farm, UUID origin, UUID cattle, UUID worker) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            handOut(farm, origin, cattle, worker);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { handOut(farm, origin, cattle, worker); }
        });
    }

    void handOut(UUID farm, UUID origin, UUID cattle, UUID worker) {
        if (readings.recheckFor(farm, origin).isPresent()) return;
        String code = repo.cattleCode(farm, cattle);
        LocalDateTime now = clock.now().truncatedTo(ChronoUnit.MINUTES);
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        for (UUID who : readings.recheckers(farm, cattle, worker, now.toLocalDate())) {
            for (int slot = 0; slot < SLOTS; slot++) {
                LocalDateTime at = now.plusMinutes((long) slot * MINUTES);
                try {
                    tx.executeWithoutResult(s -> {
                        var task = work.create(farm, "recheck:" + origin + ":" + who + ":" + at,
                                new CreateRequest("Kiểm tra lại · " + code, "Chủ trại chưa đồng ý phiếu khẩn; đo lại con này",
                                        at, now.plusHours(DUE_HOURS), Priority.URGENT, who, at.plusMinutes(MINUTES)));
                        repo.put(farm, task.id(), ReadingReviewService.TYPE, "light",
                                AcceptanceService.typeOf(ReadingReviewService.TYPE).evidence());
                        readings.recheck(farm, task.id(), origin, cattle);
                    });
                    return;
                } catch (RuntimeException busy) {
                    log.debug("Re-check of {} not given to {} at {}: {}", origin, who, at, busy.getMessage());
                }
            }
        }
        log.warn("Re-check of work {} could not be handed out; the owner gives it by hand", origin);
    }
}
