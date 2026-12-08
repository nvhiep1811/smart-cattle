package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeterUsage;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationState;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationView;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiQuota;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsageView;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** SQL-only public projections. REQUIRED joins the entitlement reader's repeatable-read snapshot. */
@Service
@RequiredArgsConstructor
public class AiUsageReadService {
    private final TenantAccessPolicy access;
    private final AiQuotaResolver quotas;
    private final AiUsageRepository repository;
    private final Clock aiUsageClock;
    private final PlatformTransactionManager transactions;

    public AiUsageView get(UUID farmId, Instant at) {
        if (farmId == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return read(() -> {
            UUID actor = access.require(farmId, false).getUser().getId();
            repository.authorize(farmId, actor, false);
            AiPeriod period = AiPeriod.at(at);
            var meters = new ArrayList<AiMeterUsage>();
            for (AiMeter meter : AiMeter.values()) {
                AiQuota quota;
                try { quota = quotas.resolve(farmId, meter, at); }
                catch (AppException failure) {
                    if (failure.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) throw failure;
                    throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
                }
                var bucket = AiQuotaResolver.usesOwnerTerm(quota)
                        ? repository.readOwnerBucket(quotas.ownerOf(farmId), meter, period)
                        : repository.readBucket(farmId, meter, period);
                meters.add(new AiMeterUsage(meter, quota.state(), quota.limit(), bucket.used(), bucket.reserved(),
                        AiUsageDtos.remaining(quota.limit(), bucket.used(), bucket.reserved()), quota.purchasedCoverageEnd()));
            }
            return new AiUsageView(period, List.copyOf(meters));
        });
    }

    public AiOperationView status(UUID farmId, UUID operationId) {
        if (farmId == null || operationId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return read(() -> {
            UUID actor = access.require(farmId, false).getUser().getId();
            repository.authorize(farmId, actor, false);
            var operation = repository.findOwned(farmId, actor, operationId)
                    .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
            AiOperationResultRef result = null;
            if (operation.state() == AiOperationState.SUCCEEDED) {
                if (!repository.readableResult(operation, aiUsageClock.instant())) {
                    throw new AiUsageException(ErrorCode.AI_REQUEST_EXPIRED);
                }
                var ref = operation.result();
                result = new AiOperationResultRef(ref.kind(), ref.resourceId(), ref.draftKind(), ref.proposalId());
            }
            return new AiOperationView(operation.id(), operation.kind(), operation.state(), operation.period(),
                    operation.deadline(), result, operation.errorCode());
        });
    }

    private <T> T read(Supplier<T> query) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setReadOnly(true);
        tx.setTimeout(10);
        try { return tx.execute(status -> query.get()); }
        catch (DataAccessException | TransactionException unavailable) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
