package com.smartcattle.core_service.domain.operations.work;

import java.time.LocalDateTime;
import java.util.UUID;

/** Business-local occurrence time; JDBC representations stay in the repository. */
record SharedFeedingSlot(UUID id, UUID roundId, LocalDateTime occurrenceAt) { }
