package com.smartcattle.core_service.domain.catalog.api;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import java.util.UUID;

/** Tenant-authorized lookups; capacity writers retain their outer farm lock. */
public interface CatalogLookup {
    BarnResponse requireBarn(UUID farm, UUID id);
    BatchResponse requireBatch(UUID farm, UUID id);
}
