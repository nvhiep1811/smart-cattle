package com.smartcattle.core_service.domain.catalog.api;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import java.util.UUID;

/** Publication joins the catalog writer's current farm-serialized transaction. */
public interface CatalogChangePublisher {
    void barn(UUID actor, BarnResponse row);
    void batch(UUID actor, BatchResponse row);
    /** A barn removed outright; every member sees barns, so the tombstone needs no visibility rule. */
    void deletedBarn(UUID farm, UUID actor, UUID id);
    /** A lot removed outright; every member sees lots, so the tombstone needs no visibility rule. */
    void deletedBatch(UUID farm, UUID actor, UUID id);
}
