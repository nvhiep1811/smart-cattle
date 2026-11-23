package com.smartcattle.core_service.domain.farm.spi;

import java.util.UUID;

/** Operations-owned reassignment of a leaving worker's open standalone task, inside Farm's locked transaction. */
public interface WorkerTaskHandover {
    void reassign(UUID farm, UUID task, long expectedVersion, UUID fromMembership, UUID toMembership);
}
