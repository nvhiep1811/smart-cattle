package com.smartcattle.core_service.domain.reporting.api;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.reporting.repository.HerdReportRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ScopedHerdCounts {
    private final FarmCommandGuard guard;
    private final HerdReportRepository reports;

    public record Group(boolean barn, UUID id, String name, long cattleCount) {}

    @Transactional(readOnly = true)
    public List<Group> matching(UUID farm, String normalizedName) {
        guard.authorize(farm, true);
        if (normalizedName == null || normalizedName.isBlank()) return List.of();
        var matches = reports.matchingActiveGroups(farm, normalizedName);
        // As in catalog lookups, the 51st candidate signals an incomplete set. Never resolve from a sample.
        return matches.size() > 50 ? List.of() : matches;
    }
}
