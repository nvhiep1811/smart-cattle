package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationState;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository.Operation;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Bounded local reconciliation. Admission proofs are discovered from SQL, never from HTTP. */
@Service
@Slf4j
public class AiUsageRecoveryService {
    private static final Duration TOMBSTONE_RETENTION = Duration.ofDays(90);
    private final AiUsageRepository repository;
    private final AiResultEvidenceReader evidence;
    private final AiUsageProperties properties;
    private final Clock aiUsageClock;
    private final MeterRegistry metrics;
    private final PlatformTransactionManager transactions;
    private final OwnerAiWindowRepository windows;
    private final AiAddonFallbackAllocator addonAllocator;

    @Autowired
    public AiUsageRecoveryService(
            AiUsageRepository repository,
            AiResultEvidenceReader evidence,
            AiUsageProperties properties,
            Clock aiUsageClock,
            MeterRegistry metrics,
            PlatformTransactionManager transactions,
            OwnerAiWindowRepository windows,
            @Autowired(required = false) AiAddonFallbackAllocator addonAllocator) {
        this.repository = repository;
        this.evidence = evidence;
        this.properties = properties;
        this.aiUsageClock = aiUsageClock;
        this.metrics = metrics;
        this.transactions = transactions;
        this.windows = windows;
        this.addonAllocator = addonAllocator;
    }

    public AiUsageRecoveryService(
            AiUsageRepository repository,
            AiResultEvidenceReader evidence,
            AiUsageProperties properties,
            Clock aiUsageClock,
            MeterRegistry metrics,
            PlatformTransactionManager transactions) {
        this(repository, evidence, properties, aiUsageClock, metrics, transactions, null, null);
    }

    public int reconcile(Instant now, int limit) {
        validate(now, limit);
        var candidates = transaction(() -> repository.recoveryCandidates(now, limit));
        int changed = 0;
        for (var candidate : candidates) {
            try {
                String resolution = transaction(() -> recover(candidate));
                if (resolution != null) {
                    changed++;
                    metrics.counter("smartcattle.ai.usage.recovery.resolved", "meter", candidate.meter().name(),
                            "state", resolution, "reason", "DEADLINE_OR_DURABLE_RESULT").increment();
                }
                metrics.summary("smartcattle.ai.usage.recovery.pending_age_seconds", "meter", candidate.meter().name(),
                        "state", candidate.state().name()).record(Math.max(0, Duration.between(candidate.createdAt(), aiUsageClock.instant()).toSeconds()));
            } catch (AppException failure) {
                metrics.counter("smartcattle.ai.usage.recovery.failed", "meter", candidate.meter().name(),
                        "reason", "LOCAL_RECONCILIATION_UNAVAILABLE").increment();
                log.warn("AI usage recovery candidate could not be reconciled");
            }
        }
        return changed;
    }

    public int purgeTombstones(Instant now, int limit) {
        validate(now, limit);
        var candidates = transaction(() -> repository.retentionCandidates(now.minus(TOMBSTONE_RETENTION), limit));
        int deleted = 0;
        for (var candidate : candidates) {
            try {
                boolean purged = transaction(() -> {
                    var locked = lock(candidate);
                    if (locked.isEmpty()) return false;
                    var stored = locked.orElseThrow();
                    return terminal(stored.state()) && repository.purgeTerminal(stored, aiUsageClock.instant().minus(TOMBSTONE_RETENTION));
                });
                if (purged) {
                    deleted++;
                    metrics.counter("smartcattle.ai.usage.recovery.purged", "meter", candidate.meter().name()).increment();
                }
            } catch (AppException failure) {
                log.warn("AI usage terminal retention candidate could not be purged");
            }
        }
        return deleted;
    }

    private String recover(Operation candidate) {
        var locked = lock(candidate);
        if (locked.isEmpty()) return null;
        var stored = locked.orElseThrow();
        if (terminal(stored.state())) return null;
        if (stored.state() != AiOperationState.RESERVED) {
            var result = evidence.find(stored, aiUsageClock);
            if (result.isPresent()) {
                Instant reconciledAt = aiUsageClock.instant();
                repository.reconcileSuccess(stored, result.orElseThrow(), reconciledAt);
                boolean committedWindow = windows != null && windows.commitAllocation(stored.id(), reconciledAt).isPresent();
                if (!committedWindow && addonAllocator != null) {
                    addonAllocator.commitIfAddon(stored.id(), reconciledAt);
                }
                return "SUCCEEDED";
            }
        }
        Instant now = aiUsageClock.instant(); // Fresh after all lock waits; client retries never extend it.
        if (now.isBefore(stored.deadline())) return null;
        repository.expire(stored, now);
        if (windows != null) {
            windows.releaseAllocation(stored.id(), now);
        }
        if (addonAllocator != null) {
            addonAllocator.releaseIfAddon(stored.id(), now);
        }
        return stored.state() == AiOperationState.RESERVED ? "FAILED" : "ABANDONED";
    }

    private Optional<Operation> lock(Operation candidate) {
        // Background work defers an in-flight farm; it must not block the rest of a bounded global batch.
        if (!repository.tryLockRecoveryFarm(candidate.farm())) return Optional.empty();
        repository.lockBucket(candidate.farm(), candidate.meter(), candidate.period(), false);
        return Optional.of(repository.lockOperation(candidate.handle()));
    }

    private boolean terminal(AiOperationState state) {
        return state == AiOperationState.SUCCEEDED || state == AiOperationState.FAILED || state == AiOperationState.ABANDONED;
    }

    private void validate(Instant now, int limit) {
        if (now == null || limit < 1 || limit > properties.batchSize()) throw new IllegalArgumentException("Invalid AI recovery batch");
    }

    private <T> T transaction(Supplier<T> action) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setTimeout(30);
        try { return tx.execute(status -> action.get()); }
        catch (DataAccessException | TransactionException failure) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    }
}
