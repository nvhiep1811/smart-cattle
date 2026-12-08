package com.smartcattle.core_service.domain.operations.fcr;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.Close;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.CloseRequest;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.LateChange;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closing an FCR period, the way books close a month: the owner keeps the numbers of a period whose FCR can be
 * computed. Later writes still land (a hand-in kept with no signal, a price correction); they are read back as late
 * changes against the snapshot, and the owner may close the period again.
 */
@Service
@RequiredArgsConstructor
public class FcrCloseService {
    private final FarmCommandGuard guard;
    private final OperationsClock clock;
    private final FcrService fcr;
    private final FcrRepository periods;
    private final FcrCloseRepository closes;
    private final SubscriptionFeatureGuard subscriptions;

    @Transactional
    public Close close(UUID farm, UUID batch, String key, CloseRequest r) {
        guard.authorize(farm, true);
        subscriptions.requireCapability(farm, Capability.FCR_REPORT);
        String route = "/production-batches/" + batch + "/fcr-closes";
        UUID id = guard.execute(farm, true, "POST", route, key, r, UUID.class, () -> {
            periods.requireBatch(farm, batch);
            valid(r.from() != null && r.to() != null && r.from().isBefore(r.to())
                            && Duration.between(r.from(), r.to()).compareTo(Duration.ofDays(366)) <= 0
                            && !r.to().isAfter(clock.now()),
                    "A closed period is [from, to), in the past and at most 366 days");
            UUID actor = guard.authorize(farm, true);
            FcrPolicy.Result result = fcr.evaluatePeriod(farm, batch, r.from(), r.to());
            if (result.fcr() == null || !result.reasons().isEmpty())
                throw new AppException(ErrorCode.CONFLICT, "The period's FCR cannot be computed yet: " + result.reasons());
            closes.supersede(farm, batch, r.from(), r.to());
            UUID created = UUID.randomUUID();
            String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
            closes.insert(created, farm, batch, r.from(), r.to(), result.fcr(), result.totalFeedKg(), result.totalGainKg(),
                    closes.feedCost(farm, batch, r.from(), r.to()), note, actor);
            return created;
        });
        return closes.get(farm, id);
    }

    /** The active close of exactly this window, and what changed in it since. Caller authorized the read. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public Optional<Closed> closed(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to) {
        return closes.active(farm, batch, from, to)
                .map(c -> new Closed(c, closes.lateChanges(farm, batch, from, to, c.closedAt())));
    }

    public record Closed(Close close, List<LateChange> lateChanges) { }
}
