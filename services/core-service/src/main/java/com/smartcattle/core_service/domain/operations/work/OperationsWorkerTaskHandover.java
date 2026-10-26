package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.farm.spi.WorkerTaskHandover;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hands a task over through the normal patch command, so version, receipt and notification rules still apply. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OperationsWorkerTaskHandover implements WorkerTaskHandover {
    private final WorkTaskLifecycleService tasks;

    @Override
    public void reassign(UUID farm, UUID task, long expectedVersion, UUID toMembership) {
        tasks.patch(farm, task, "worker-offboard:" + task + ":" + expectedVersion,
                new PatchRequest(expectedVersion, null, null, false, null, null, null, toMembership));
    }
}
