package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.farm.spi.WorkerTaskHandover;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Security-only offboarding port. Farm's versioned transaction owns deduplication; Operations owns task/timing/audit. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OperationsWorkerTaskHandover implements WorkerTaskHandover {
    private final WorkTaskLifecycleService tasks;

    @Override
    public void reassign(UUID farm, UUID task, long expectedVersion, UUID fromMembership, UUID toMembership) {
        tasks.handoverForOffboarding(farm, task, expectedVersion, fromMembership, toMembership);
    }
}
