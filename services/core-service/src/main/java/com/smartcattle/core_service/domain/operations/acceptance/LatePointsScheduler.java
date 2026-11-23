package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every few minutes: excuses sale runs whose buyer did not come (Khách chưa tới), charges late work (−2 urgent, −1
 * other, once per work) and reminds the owners of urgent readings
 * still undecided after two hours (once); off with app.points.late-enabled=false.
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.points.late-enabled", havingValue = "true", matchIfMissing = true)
public class LatePointsScheduler {
    private final WorkerPointsService points;
    private final OperationsClock clock;

    @Scheduled(fixedDelayString = "${app.points.late-delay:PT5M}", initialDelayString = "${app.points.late-delay:PT5M}")
    public void scan() {
        try {
            int marked = points.markBuyerLate(clock.now(), 200);
            if (marked > 0) log.info("Marked {} sale run(s) whose buyer did not come", marked);
        } catch (RuntimeException failure) {
            log.warn("Buyer-late scan could not finish");
        }
        try {
            int written = points.chargeLate(clock.now(), 500);
            if (written > 0) log.info("Charged {} late work task(s)", written);
        } catch (RuntimeException failure) {
            log.warn("Late work scan could not finish");
        }
        try {
            points.remindUrgent(clock.now(), 200);
        } catch (RuntimeException failure) {
            log.warn("Urgent readings reminder could not finish");
        }
    }
}
