package com.smartcattle.core_service.domain.reporting.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class HerdReportDtos {
    private HerdReportDtos() { }

    public record Report(UUID farmId, Instant generatedAt, long totalCattleCount,
                         long activeCattleCount, long soldCattleCount, long exitedCattleCount,
                         List<GroupCount> byBarn, List<GroupCount> byProductionBatch) { }

    public record GroupCount(UUID id, String name, boolean unassigned, long cattleCount) { }
}
