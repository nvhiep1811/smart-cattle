package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiAdmission;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationState;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiQuota;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsagePolicyState;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Terminal;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository.Operation;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Owns short durable boundaries only. Suppliers must perform local SQL, never external I/O. */
@Service
public class AiUsageService {
    private final AiUsageRepository repository;
    private final AiQuotaResolver quotas;
    private final SubscriptionPolicyProperties policyProperties;
    private final AiUsageProperties properties;
    private final Clock aiUsageClock;
    private final MeterRegistry metrics;
    private final PlatformTransactionManager transactions;
    private final MembershipSessionAccess membershipSessions;
    private final OwnerAiWindowRepository windows;
    private final AiAddonFallbackAllocator addonAllocator;

    @Autowired
    public AiUsageService(
            AiUsageRepository repository,
            AiQuotaResolver quotas,
            SubscriptionPolicyProperties policyProperties,
            AiUsageProperties properties,
            Clock aiUsageClock,
            MeterRegistry metrics,
            PlatformTransactionManager transactions,
            MembershipSessionAccess membershipSessions,
            OwnerAiWindowRepository windows,
            @Autowired(required = false) AiAddonFallbackAllocator addonAllocator) {
        this.repository = repository;
        this.quotas = quotas;
        this.policyProperties = policyProperties;
        this.properties = properties;
        this.aiUsageClock = aiUsageClock;
        this.metrics = metrics;
        this.transactions = transactions;
        this.membershipSessions = membershipSessions;
        this.windows = windows;
        this.addonAllocator = addonAllocator;
    }

    public AiUsageService(
            AiUsageRepository repository,
            AiQuotaResolver quotas,
            SubscriptionPolicyProperties policyProperties,
            AiUsageProperties properties,
            Clock aiUsageClock,
            MeterRegistry metrics,
            PlatformTransactionManager transactions,
            MembershipSessionAccess membershipSessions) {
        this(repository, quotas, policyProperties, properties, aiUsageClock, metrics, transactions,
                membershipSessions, null, null);
    }

    public AiAdmission admit(AiRequest request) {
        if (request == null || request.farmId() == null || request.actorId() == null || request.kind() == null
                || request.targetId() == null || request.fingerprint() == null || !request.fingerprint().matches("[a-f0-9]{64}")) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        requirePrincipal(request.actorId());
        AiRequestKey key = AiRequestKey.parse(request.requestKey());
        return transaction(() -> {
            authorize(request.farmId(), request.actorId(), false);
            repository.find(request.farmId(), request.actorId(), key.value(), false); // Nonlocking discovery, never decisive.
            repository.lockFarm(request.farmId());
            // Reread after farm-lock wait; a concurrent admission may have crossed month-end.
            var discovered = repository.find(request.farmId(), request.actorId(), key.value(), false);
            Instant now = aiUsageClock.instant();
            if (discovered.isPresent()) {
                Operation existing = discovered.orElseThrow();
                repository.lockBucket(request.farmId(), existing.meter(), existing.period(), false);
                existing = repository.find(request.farmId(), request.actorId(), key.value(), true).orElseThrow();
                authorize(request.farmId(), request.actorId(), true);
                if (existing.kind() != request.kind() || !existing.target().equals(request.targetId())
                        || !existing.fingerprint().equals(request.fingerprint())) throw new AppException(ErrorCode.CONFLICT);
                return replay(existing);
            }
            if (!key.month().equals(YearMonth.from(now.atOffset(ZoneOffset.UTC)))) throw new AppException(ErrorCode.CONFLICT);
            AiPeriod period = AiPeriod.at(now);
            var bucket = repository.lockBucket(request.farmId(), request.kind().meter(), period, true);
            authorize(request.farmId(), request.actorId(), true);
            // Bucket/authorization locks can also wait across month or purchased-coverage boundaries.
            // Reject the stale selection rather than acquiring a second month's bucket out of order.
            now = aiUsageClock.instant();
            if (!key.month().equals(YearMonth.from(now.atOffset(ZoneOffset.UTC)))) throw new AppException(ErrorCode.CONFLICT);
            AiQuota quota = resolve(request, now);
            boolean useWindow = AiQuotaResolver.isWindowQuota(quota);
            UUID lockedOwner = null;
            if (useWindow) {
                if (windows == null) throw new IllegalStateException("OwnerAiWindowRepository required for v4 window quota");
                lockedOwner = quotas.ownerOf(request.farmId());
                windows.lockOwnerMeter(lockedOwner, request.kind().meter());
                now = aiUsageClock.instant();
                if (!key.month().equals(YearMonth.from(now.atOffset(ZoneOffset.UTC)))) {
                    throw new AppException(ErrorCode.CONFLICT);
                }
                quota = resolve(request, now);
                // A term can change while waiting. Never admit against a different, unlocked meter.
                if (!AiQuotaResolver.isWindowQuota(quota) || !lockedOwner.equals(quotas.ownerOf(request.farmId()))) {
                    throw new AppException(ErrorCode.CONFLICT);
                }
            } else if (AiQuotaResolver.usesOwnerTerm(quota)) {
                UUID owner = quotas.ownerOf(request.farmId());
                repository.lockOwnerBucket(owner, request.kind().meter(), period);
                now = aiUsageClock.instant();
                if (!key.month().equals(YearMonth.from(now.atOffset(ZoneOffset.UTC)))) {
                    throw new AppException(ErrorCode.CONFLICT);
                }
                quota = resolve(request, now);
                if (AiQuotaResolver.isWindowQuota(quota)) throw new AppException(ErrorCode.CONFLICT);
                if (AiQuotaResolver.usesOwnerTerm(quota)) {
                    if (!owner.equals(quotas.ownerOf(request.farmId()))) throw new AppException(ErrorCode.CONFLICT);
                    bucket = repository.readOwnerBucket(owner, request.kind().meter(), period);
                }
            }
            if (quota.state() == AiUsagePolicyState.UNCONFIGURED) deny(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, request);
            if (quota.snapshot() != null) {
                Capability capability = request.kind().meter() == AiUsageDtos.AiMeter.AGENT ? Capability.AI_AGENT : Capability.AI_VISION;
                if (!quota.snapshot().policy().capabilities().contains(capability)) deny(ErrorCode.FEATURE_NOT_INCLUDED, request);
            }
            if (useWindow) {
                var activeWindow = windows.findActiveWindow(lockedOwner, request.kind().meter(), now, true).orElse(null);
                long used = activeWindow == null ? 0L : activeWindow.used();
                long reserved = activeWindow == null ? 0L : activeWindow.reserved();
                long remaining = quota.limit() == null ? Long.MAX_VALUE : AiUsageDtos.remaining(quota.limit(), used, reserved);
                boolean useAddon = false;
                if (remaining == 0L) {
                    if (addonAllocator != null && addonAllocator.remainingBalance(lockedOwner, request.kind().meter(), now) > 0L) {
                        useAddon = policyProperties.mode() == EnforcementMode.ENFORCE;
                    } else {
                        deny(ErrorCode.AI_USAGE_LIMIT_EXCEEDED, request);
                    }
                }
                Operation op = repository.reserve(request, key, period, AiQuotaResolver.ledgerQuota(quota),
                        now, now.plus(properties.deadline()));
                if (useAddon) {
                    if (addonAllocator.tryReserveOne(op.id(), lockedOwner, request.kind().meter(), now).isEmpty()) {
                        throw new AppException(ErrorCode.AI_USAGE_LIMIT_EXCEEDED);
                    }
                } else if (remaining > 0L && (quota.limit() == null || quota.limit() > 0L)) {
                    var targetWin = activeWindow != null ? activeWindow
                            : windows.openWindow(lockedOwner, request.kind().meter(), now,
                                    now.plus(AiQuotaResolver.windowHours(quota), ChronoUnit.HOURS));
                    windows.reservePlanWindowSlot(op.id(), lockedOwner, request.kind().meter(), targetWin.id());
                }
                return new Accepted(op.handle());
            }
            if (quota.limit() != null && AiUsageDtos.remaining(quota.limit(), bucket.used(), bucket.reserved()) == 0L) {
                deny(ErrorCode.AI_USAGE_LIMIT_EXCEEDED, request);
            }
            return new Accepted(repository.reserve(request, key, period, AiQuotaResolver.ledgerQuota(quota),
                    now, now.plus(properties.deadline())).handle());
        });
    }

    public boolean dispatch(AiAdmissionHandle handle) {
        requireHandle(handle); requirePrincipal(handle.actorId());
        return transaction(() -> {
            var stored = lock(handle);
            authorize(handle.farmId(), handle.actorId(), true);
            return repository.dispatch(stored, aiUsageClock.instant());
        });
    }

    public <T> T complete(AiAdmissionHandle handle, Supplier<AiCompletion<T>> writer) {
        return complete(handle, () -> { }, writer);
    }

    /** Trusted local SQL only: acquire any wider ordered authority set inside this transaction, before quota locks. */
    public <T> T complete(AiAdmissionHandle handle, Runnable beforeLocks, Supplier<AiCompletion<T>> writer) {
        requireHandle(handle); requirePrincipal(handle.actorId());
        if (writer == null || beforeLocks == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return transaction(() -> {
            beforeLocks.run();
            var stored = lock(handle);
            authorize(handle.farmId(), handle.actorId(), true);
            Instant now = aiUsageClock.instant();
            if (!now.isBefore(stored.deadline())) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            if (stored.state() != AiOperationState.DISPATCHED && stored.state() != AiOperationState.UNCERTAIN) {
                throw new AppException(ErrorCode.CONFLICT);
            }
            AiCompletion<T> completion = writer.get();
            if (completion == null || completion.response() == null) throw new AppException(ErrorCode.CONFLICT);
            repository.validateResult(stored, completion.result());
            // Recheck deadline after local persistence, so a slow writer cannot commit a late result.
            now = aiUsageClock.instant();
            if (!now.isBefore(stored.deadline())) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            repository.succeed(stored, completion.result(), now);
            commitQuotaAllocation(stored, now);
            return completion.response();
        });
    }

    /** Trusted internal failure evidence can release owned work even after membership revocation. */
    public void fail(AiAdmissionHandle handle, AiFailureEvidence evidence, ErrorCode code) {
        requireHandle(handle);
        if (evidence == null || code == null || !code.getHttpStatus().isError()) throw new AppException(ErrorCode.INVALID_INPUT);
        transaction(() -> {
            var stored = lock(handle);
            if (terminal(stored.state())) return null;
            Instant now = aiUsageClock.instant();
            repository.fail(stored, evidence == AiFailureEvidence.UNKNOWN, code, now);
            if (evidence != AiFailureEvidence.UNKNOWN) {
                releaseQuotaAllocation(stored, now);
            }
            return null;
        });
    }

    /** Optional local failure history is subject to the same actor, fence and deadline as completion. */
    public boolean failWithHistory(AiAdmissionHandle handle, AiFailureEvidence evidence, ErrorCode code, Runnable writer) {
        requireHandle(handle); requirePrincipal(handle.actorId());
        if (evidence == null || code == null || !code.getHttpStatus().isError() || writer == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return transaction(() -> {
            var stored = lock(handle);
            Instant now = aiUsageClock.instant();
            // Once failure was recorded (including UNCERTAIN), no second exchange may be appended.
            if (stored.state() != AiOperationState.DISPATCHED || !now.isBefore(stored.deadline())) return false;
            authorize(handle.farmId(), handle.actorId(), true);
            writer.run();
            now = aiUsageClock.instant();
            if (!now.isBefore(stored.deadline())) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            repository.fail(stored, evidence == AiFailureEvidence.UNKNOWN, code, now);
            if (evidence != AiFailureEvidence.UNKNOWN) {
                releaseQuotaAllocation(stored, now);
            }
            return true;
        });
    }

    private void commitQuotaAllocation(Operation stored, Instant now) {
        var committed = windows == null ? java.util.Optional.<OwnerAiWindowRepository.WindowState>empty()
                : windows.commitAllocation(stored.id(), now);
        if (committed.isPresent()) {
            var win = committed.get();
            try {
                var currentQuota = quotas.resolve(stored.farm(), stored.meter(), now);
                if (currentQuota.limit() != null && currentQuota.limit() > 0L) {
                    long rem = AiUsageDtos.remaining(currentQuota.limit(), win.used(), win.reserved());
                    long limit = currentQuota.limit();
                    for (int pct : new int[] {20, 10, 0}) {
                        boolean crossed = pct == 0 ? rem == 0L : rem * 100L <= limit * pct;
                        if (crossed && windows.recordAlertIfFirst(win.ownerId(), win.id(), stored.meter(), pct)) {
                            metrics.counter("smartcattle.ai.window.threshold_crossed",
                                    "meter", stored.meter().name(), "threshold", String.valueOf(pct)).increment();
                        }
                    }
                }
            } catch (AppException ignored) {
                // Alert check is best-effort; never fail an already-succeeded AI completion.
            }
        } else if (addonAllocator != null) {
            addonAllocator.commitIfAddon(stored.id(), now);
        }
    }

    private void releaseQuotaAllocation(Operation stored, Instant now) {
        if (windows != null) {
            windows.releaseAllocation(stored.id(), now);
        }
        if (addonAllocator != null) {
            addonAllocator.releaseIfAddon(stored.id(), now);
        }
    }

    private void authorize(UUID farm, UUID actor, boolean lock) {
        repository.authorize(farm, actor, lock);
        membershipSessions.require(farm, actor);
    }

    private Operation lock(AiAdmissionHandle handle) {
        repository.lockFarm(handle.farmId());
        repository.lockBucket(handle.farmId(), handle.meter(), handle.period(), false);
        return repository.lockOperation(handle);
    }

    private AiAdmission replay(Operation operation) {
        return switch (operation.state()) {
            case SUCCEEDED -> new Replay(operation.result());
            case FAILED, ABANDONED -> new Terminal(operation.errorCode());
            case RESERVED, DISPATCHED, UNCERTAIN -> new Pending(operation.id(), operation.deadline());
        };
    }

    private AiQuota resolve(AiRequest request, Instant now) {
        try { return quotas.resolve(request.farmId(), request.kind().meter(), now); }
        catch (AppException failure) {
            if (failure.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE
                    && failure.getErrorCode() != ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE) {
                throw failure;
            }
            return new AiQuota(AiUsagePolicyState.UNCONFIGURED, null, null, null);
        }
    }

    private void deny(ErrorCode reason, AiRequest request) {
        if (policyProperties.mode() == EnforcementMode.ENFORCE) throw new AppException(reason);
        if (policyProperties.mode() == EnforcementMode.OBSERVE) {
            metrics.counter("smartcattle.ai.usage.would_deny", "reason", reason.name(), "meter", request.kind().meter().name()).increment();
        }
    }

    private void requirePrincipal(UUID actor) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (!actor.equals(user.getId())) throw new AppException(ErrorCode.FORBIDDEN);
    }

    private void requireHandle(AiAdmissionHandle handle) {
        if (handle == null) throw new AppException(ErrorCode.INVALID_INPUT);
    }

    private boolean terminal(AiOperationState state) {
        return state == AiOperationState.SUCCEEDED || state == AiOperationState.FAILED || state == AiOperationState.ABANDONED;
    }

    private <T> T transaction(Supplier<T> action) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setTimeout(30);
        try { return tx.execute(status -> action.get()); }
        catch (DataAccessException | TransactionException failure) {
            // Includes ambiguous commit acknowledgement: no new dispatch permission, no sensitive SQL/cause.
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
