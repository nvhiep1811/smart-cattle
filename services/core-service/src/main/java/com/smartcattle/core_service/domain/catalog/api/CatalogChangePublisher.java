package com.smartcattle.core_service.domain.catalog.api;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import java.util.UUID;

/** Publication joins the catalog writer's current farm-serialized transaction. */
public interface CatalogChangePublisher {
    void barn(UUID actor, BarnResponse row);
    void batch(UUID actor, BatchResponse row);
}
