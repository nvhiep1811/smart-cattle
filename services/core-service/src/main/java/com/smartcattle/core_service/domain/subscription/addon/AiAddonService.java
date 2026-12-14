package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonLotDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonLotsOverviewDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonOrderDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonSkuDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.PrepareAiAddonOrderRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-scoped AI add-on catalog, separate order preparation (High 04), idempotent settlement, and lot reads.
 * Feature-flagged OFF by default via {@code app.subscription.addons.enabled=false}.
 */
@Service
@RequiredArgsConstructor
public class AiAddonService {
    private static final Duration ORDER_TTL = Duration.ofMinutes(30);

    private final AiAddonProperties properties;
    private final AiAddonRepository repository;
    private final TenantAccessPolicy access;
    private final Clock aiUsageClock;

    @Transactional(readOnly = true)
    public List<AiAddonSkuDto> listPublicCatalog() {
        if (!properties.enabled()) {
            return List.of();
        }
        return repository.listActiveSkus();
    }

    @Transactional
    public AiAddonOrderDto prepareOrder(UUID farmId, PrepareAiAddonOrderRequest request) {
        if (!properties.enabled()) {
            throw new AppException(ErrorCode.FEATURE_NOT_INCLUDED);
        }
        var membership = access.require(farmId, true);
        UUID ownerId = membership.getUser().getId();
        String key = request.idempotencyKey().trim();
        if (key.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }

        var existing = repository.findOrderByIdempotency(farmId, ownerId, key);
        if (existing.isPresent()) {
            AiAddonOrderDto found = existing.get();
            if (!found.skuId().equals(request.skuId()) || found.skuRevision() != request.expectedRevision()) {
                throw new AppException(ErrorCode.CONFLICT);
            }
            return found;
        }

        AiAddonSkuDto sku = repository.findSkuById(request.skuId())
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!"ACTIVE".equals(sku.status()) || sku.meter() != AiMeter.VISION) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        if (sku.revision() != request.expectedRevision()) {
            throw new AppException(ErrorCode.CONFLICT);
        }

        Instant now = aiUsageClock.instant();
        return repository.insertPreparedOrder(farmId, ownerId, ownerId, key, sku, now, now.plus(ORDER_TTL));
    }

    /**
     * Verified payment settlement for an add-on order.
     * Idempotent by {@code source_order_id}: never double-grants, never modifies owner_plan_terms,
     * never changes plan expiry, never triggers renewal reminders, and never enters MRR.
     */
    @Transactional
    public AiAddonLotDto settleVerifiedOrder(UUID orderId, String providerChannel, String providerReference, Instant paidAt) {
        if (orderId == null || paidAt == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return repository.settlePaidOrder(orderId, providerChannel, providerReference, paidAt)
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Transactional(readOnly = true)
    public AiAddonLotsOverviewDto getOwnerLots(UUID farmId) {
        var membership = access.require(farmId, true);
        UUID ownerId = membership.getUser().getId();
        Instant now = aiUsageClock.instant();
        List<AiAddonLotDto> lots = repository.listActiveLots(ownerId, now);
        long total = lots.stream().mapToLong(AiAddonLotDto::availableCredits).sum();
        return new AiAddonLotsOverviewDto(properties.enabled(), total, lots);
    }
}
