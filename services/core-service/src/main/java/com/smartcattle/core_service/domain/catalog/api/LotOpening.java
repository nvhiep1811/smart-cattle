package com.smartcattle.core_service.domain.catalog.api;

import java.time.LocalDate;
import java.util.UUID;

/** A running lot opened in an empty barn, as the owner would open it; the caller holds the farm lock. */
public interface LotOpening {
    UUID open(UUID farm, String name, LocalDate startDate, UUID barn);
}
