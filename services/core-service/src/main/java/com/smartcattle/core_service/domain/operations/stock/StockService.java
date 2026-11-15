package com.smartcattle.core_service.domain.operations.stock;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.ActivateStockRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.MovementType;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockAdjustmentRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItem;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockLedgerEntry;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockQuantityRequest;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.ThresholdPatchRequest;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class StockService {
    private final FarmCommandGuard guard;
    private final StockRepository repository;
    private final StockAlertPublisher alerts;
    private final OperationsRepository operations;

    @Transactional
    public StockItem activate(UUID farmId, String idempotencyKey, ActivateStockRequest request) {
        return guard.execute(farmId, true, "POST", "/stock-items/activate", idempotencyKey, request, StockItem.class, () -> {
            UUID actorId = guard.authorize(farmId, true);
            var outcome = repository.activate(
                    farmId,
                    actorId,
                    request.itemKind(),
                    request.itemId(),
                    request.openingBalance(),
                    request.lowStockThreshold(),
                    request.reason());
            operations.audit(farmId, actorId, "CREATE", auditTable(request.itemKind()), request.itemId(),
                    "Activate physical stock tracking");
            if (outcome.alertTriggered()) {
                alerts.lowStock(farmId, outcome.item().id());
            }
            return outcome.item();
        });
    }

    @Transactional
    public StockItem updateThreshold(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String idempotencyKey,
            ThresholdPatchRequest request) {
        return guard.execute(farmId, true, "PATCH", "/stock-items/" + kind + "/" + itemId + "/threshold",
                idempotencyKey, request, StockItem.class, () -> {
                    UUID actorId = guard.authorize(farmId, true);
                    var outcome = repository.updateThreshold(
                            farmId, kind, itemId, request.expectedVersion(), request.lowStockThreshold());
                    operations.audit(farmId, actorId, "UPDATE", auditTable(kind), itemId,
                            "Update low-stock threshold");
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                    return outcome.item();
                });
    }

    @Transactional
    public StockItem receipt(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String idempotencyKey,
            StockQuantityRequest request) {
        return manualMovement(farmId, kind, itemId, "receipt", idempotencyKey, request,
                MovementType.RECEIPT, request.quantity(), false, false);
    }

    @Transactional
    public StockItem wastage(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String idempotencyKey,
            StockQuantityRequest request) {
        return manualMovement(farmId, kind, itemId, "wastage", idempotencyKey, request,
                MovementType.WASTAGE, request.quantity().negate(), true, false);
    }

    @Transactional
    public StockItem physicalReturn(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String idempotencyKey,
            StockQuantityRequest request) {
        return manualMovement(farmId, kind, itemId, "physical-return", idempotencyKey, request,
                MovementType.PHYSICAL_RETURN, request.quantity(), true, true);
    }

    @Transactional
    public StockItem adjust(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String idempotencyKey,
            StockAdjustmentRequest request) {
        return guard.execute(farmId, true, "POST", "/stock-items/" + kind + "/" + itemId + "/adjust",
                idempotencyKey, request, StockItem.class, () -> {
                    UUID actorId = guard.authorize(farmId, true);
                    valid(request.quantityDelta().signum() != 0, "Adjustment quantityDelta must be non-zero");
                    valid(request.reason() != null && !request.reason().isBlank(),
                            "Adjustment requires a non-blank reason");
                    var outcome = repository.applyManualMovement(
                            farmId, kind, itemId, request.expectedVersion(),
                            MovementType.ADJUSTMENT, request.quantityDelta(), request.reason(), actorId);
                    operations.audit(farmId, actorId, "UPDATE", auditTable(kind), itemId, request.reason().trim());
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                    return outcome.item();
                });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<StockItem> list(
            UUID farmId,
            StockItemKind itemKind,
            Boolean lowStockOnly,
            String search,
            int page,
            int size) {
        guard.authorize(farmId, false);
        validatePaging(page, size);
        return repository.listItems(farmId, itemKind, lowStockOnly, search, page, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockItem get(UUID farmId, StockItemKind itemKind, UUID itemId) {
        guard.authorize(farmId, false);
        return repository.getItem(farmId, itemKind, itemId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StockItem getByAnyId(UUID farmId, UUID idOrItemId) {
        guard.authorize(farmId, false);
        return repository.getItemByAnyId(farmId, idOrItemId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<StockLedgerEntry> ledger(UUID farmId, StockItemKind itemKind, UUID itemId, int page, int size) {
        guard.authorize(farmId, true);
        validatePaging(page, size);
        return repository.listLedger(farmId, itemKind, itemId, page, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<StockLedgerEntry> ledgerByAnyId(UUID farmId, UUID idOrItemId, int page, int size) {
        guard.authorize(farmId, true);
        validatePaging(page, size);
        return repository.listLedgerByAnyId(farmId, idOrItemId, page, size);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isTracked(UUID farmId, StockItemKind kind, UUID itemId) {
        return repository.isTracked(farmId, kind, itemId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasTreatmentConsumptionPosting(UUID farmId, UUID treatmentId) {
        return repository.hasConsumptionPosting(farmId, MovementType.ISSUE_TREATMENT, treatmentId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFeedIssue(UUID farmId, UUID feedTypeId, BigDecimal quantity, UUID feedLogId, UUID actorId) {
        repository.recordConsumptionIfTracked(
                        farmId, StockItemKind.FEED, feedTypeId, MovementType.ISSUE_FEED,
                        quantity, "DAILY_FEED_LOG", feedLogId, actorId)
                .ifPresent(outcome -> {
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFeedReplacement(
            UUID farmId,
            UUID feedTypeId,
            BigDecimal replacementQuantity,
            UUID predecessorId,
            UUID replacementLogId,
            UUID actorId) {
        repository.recordFeedReplacementIfTracked(
                        farmId, feedTypeId, replacementQuantity, predecessorId, replacementLogId, actorId)
                .ifPresent(outcome -> {
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTreatmentIssue(
            UUID farmId,
            UUID medicationId,
            BigDecimal quantityUsed,
            UUID treatmentId,
            UUID actorId) {
        if (medicationId == null) {
            return;
        }
        repository.recordConsumptionIfTracked(
                        farmId, StockItemKind.MEDICATION, medicationId, MovementType.ISSUE_TREATMENT,
                        quantityUsed, "TREATMENT_RECORD", treatmentId, actorId)
                .ifPresent(outcome -> {
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                });
    }

    private StockItem manualMovement(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            String actionPath,
            String idempotencyKey,
            StockQuantityRequest request,
            MovementType movementType,
            BigDecimal quantityDelta,
            boolean reasonRequired,
            boolean allowConsumptionSource) {
        return guard.execute(farmId, true, "POST", "/stock-items/" + kind + "/" + itemId + "/" + actionPath,
                idempotencyKey, request, StockItem.class, () -> {
                    UUID actorId = guard.authorize(farmId, true);
                    if (reasonRequired) {
                        valid(request.reason() != null && !request.reason().isBlank(),
                                movementType.name() + " requires a non-blank reason");
                    }
                    String normalizedSourceType = normalizeConsumptionSource(
                            kind, request.sourceType(), request.sourceId(), allowConsumptionSource, movementType);
                    UUID normalizedSourceId = normalizedSourceType == null ? null : request.sourceId();
                    var outcome = repository.applyManualMovement(
                            farmId, kind, itemId, request.expectedVersion(),
                            movementType, quantityDelta, request.reason(),
                            normalizedSourceType, normalizedSourceId, actorId);
                    operations.audit(farmId, actorId, "UPDATE", auditTable(kind), itemId,
                            request.reason() != null && !request.reason().isBlank()
                                    ? request.reason().trim()
                                    : movementType.name());
                    if (outcome.alertTriggered()) {
                        alerts.lowStock(farmId, outcome.item().id());
                    }
                    return outcome.item();
                });
    }

    private static String normalizeConsumptionSource(
            StockItemKind kind,
            String rawSourceType,
            UUID sourceId,
            boolean allowConsumptionSource,
            MovementType movementType) {
        String cleanType = rawSourceType == null ? null : rawSourceType.trim();
        if (cleanType != null && cleanType.isEmpty()) {
            cleanType = null;
        }
        if (cleanType == null && sourceId == null) {
            return null;
        }
        valid(allowConsumptionSource, movementType.name() + " does not accept a consumption source");
        valid(cleanType != null && sourceId != null, "Both sourceType and sourceId are required together");
        String expectedType = kind == StockItemKind.FEED ? "DAILY_FEED_LOG" : "TREATMENT_RECORD";
        valid(expectedType.equals(cleanType), "Invalid sourceType for " + kind.name() + ": expected " + expectedType);
        return cleanType;
    }

    private static Table auditTable(StockItemKind kind) {
        return kind == StockItemKind.FEED ? Table.FEED_TYPE : Table.MEDICATION;
    }

    private static void validatePaging(int page, int size) {
        valid(page >= 0, "Page index must be non-negative");
        valid(size >= 1 && size <= 100, "Page size must be between 1 and 100");
    }
}
