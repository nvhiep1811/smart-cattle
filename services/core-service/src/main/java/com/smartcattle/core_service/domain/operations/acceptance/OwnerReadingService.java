package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.api.CattleIsolation;
import com.smartcattle.core_service.domain.cattle.api.CattleWeighIns;
import com.smartcattle.core_service.domain.operations.acceptance.OwnerReadingDtos.OwnerReadingRequest;
import com.smartcattle.core_service.domain.operations.acceptance.OwnerReadingDtos.OwnerReadingResult;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner self-recorded cow readings (Đợt 1c, spec 5.8): weight, temperature, and condition without photos.
 * Takes effect immediately, writes "Chủ trại ghi · không ảnh · HH:mm", opens a health case when signs/fever are
 * present, and optionally moves a cow showing signs to an active isolation barn while keeping its lot.
 */
@Service
@RequiredArgsConstructor
public class OwnerReadingService {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private final FarmCommandGuard guard;
    private final ReadingsRepository readings;
    private final OperationsClock clock;
    private final HealthSignBook signBook;
    private final ReadingsTriage triage;
    private final CattleWeighIns weighIns;
    private final CattleIsolation isolation;
    private final HealthService health;

    @Transactional
    public OwnerReadingResult record(UUID farm, UUID cattleId, String key, OwnerReadingRequest r) {
        return guard.execute(farm, true, "POST", "/cattle/" + cattleId + "/owner-readings", key, r,
                OwnerReadingResult.class, () -> {
                    UUID actor = guard.authorize(farm, true);
                    String status = readings.cattleStatus(farm, cattleId)
                            .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND,
                                    "Resource not found in selected farm"));
                    if (!"ACTIVE".equals(status)) {
                        throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active on this farm");
                    }

                    var signs = r.signs() == null ? List.<String>of() : r.signs().stream().distinct().toList();
                    var others = r.otherSigns() == null ? List.<String>of()
                            : r.otherSigns().stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
                    boolean hasCondition = r.healthy() != null || !signs.isEmpty() || !others.isEmpty();
                    if (r.weightKg() == null && r.temperature() == null && !hasCondition) {
                        throw new AppException(ErrorCode.INVALID_INPUT,
                                "Enter at least one reading (weight, temperature, or condition)");
                    }

                    try {
                        signBook.triage(farm, signs, r.temperature());
                    } catch (AppException e) {
                        throw new AppException(ErrorCode.INVALID_INPUT, "healthy: " + e.getMessage());
                    }

                    var lookup = signBook.lookup(farm);
                    var signals = triage.triage(r.temperature(), null, null, signs, others.size(), List.of(), lookup)
                            .signals();
                    if (Boolean.TRUE.equals(r.healthy()) && !signals.isEmpty()) {
                        throw new AppException(ErrorCode.INVALID_INPUT,
                                "healthy: A cow showing signs of illness is not healthy");
                    }
                    if (Boolean.FALSE.equals(r.healthy())) {
                        throw new AppException(ErrorCode.INVALID_INPUT,
                                "healthy: Not healthy is told by the signs the cow shows");
                    }

                    Boolean storedHealthy = !signals.isEmpty() ? Boolean.FALSE
                            : (Boolean.TRUE.equals(r.healthy()) ? Boolean.TRUE : null);

                    LocalDateTime now = clock.now().withNano(0);
                    String heading = "Chủ trại ghi · không ảnh · " + now.format(CLOCK);

                    if (r.isolationBarnId() != null) {
                        if (signals.isEmpty()) {
                            throw new AppException(ErrorCode.INVALID_INPUT,
                                    "isolationBarnId: Only a cow showing signs goes into isolation");
                        }
                        try {
                            isolation.isolate(farm, cattleId, r.isolationBarnId(), actor, now, heading);
                        } catch (AppException e) {
                            throw new AppException(e.getErrorCode(), "isolationBarnId: " + e.getMessage());
                        }
                    }

                    if (r.weightKg() != null) {
                        weighIns.weighIn(farm, cattleId, actor, now, r.weightKg(), heading);
                    }

                    UUID healthRecordId = null;
                    if (r.temperature() != null || storedHealthy != null || !signs.isEmpty() || !others.isEmpty()) {
                        String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
                        healthRecordId = health.acceptedReading(farm, actor, cattleId, now, r.temperature(),
                                storedHealthy, signs, others, note, heading);
                    }

                    boolean caseOpened = !signals.isEmpty();
                    return new OwnerReadingResult(cattleId, healthRecordId, r.isolationBarnId(), caseOpened, now);
                });
    }
}
