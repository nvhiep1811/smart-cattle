package com.smartcattle.core_service.domain.operations.stock;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.MovementType;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItem;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockLedgerEntry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Repository
@RequiredArgsConstructor
public class StockRepository {
    private static final String STOCK_SELECT = """
            SELECT s.id,
                   s.farm_id,
                   s.item_kind,
                   s.item_id,
                   COALESCE(ft.name, med.name) AS item_name,
                   COALESCE(ft.status, med.status) AS catalog_status,
                   s.unit,
                   s.on_hand_quantity,
                   s.low_stock_threshold,
                   (s.low_stock_threshold IS NOT NULL AND s.on_hand_quantity <= s.low_stock_threshold) AS low_stock,
                   s.low_stock_alert_active,
                   s.low_stock_alert_epoch,
                   s.version,
                   s.activated_at,
                   s.activated_by,
                   s.updated_at
            FROM inventory_stock_items s
            LEFT JOIN feed_types ft ON s.item_kind = 'FEED' AND ft.farm_id = s.farm_id AND ft.id = s.item_id
            LEFT JOIN medications med ON s.item_kind = 'MEDICATION' AND med.farm_id = s.farm_id AND med.id = s.item_id
            """;

    private static final RowMapper<StockItem> STOCK_ITEM_MAPPER = (rs, rowNum) -> new StockItem(
            rs.getObject("id", UUID.class),
            rs.getObject("farm_id", UUID.class),
            StockItemKind.valueOf(rs.getString("item_kind")),
            rs.getObject("item_id", UUID.class),
            rs.getString("item_name"),
            rs.getString("catalog_status"),
            rs.getString("unit"),
            rs.getBigDecimal("on_hand_quantity"),
            rs.getBigDecimal("low_stock_threshold"),
            rs.getBoolean("low_stock"),
            rs.getBoolean("low_stock_alert_active"),
            rs.getLong("low_stock_alert_epoch"),
            rs.getLong("version"),
            rs.getTimestamp("activated_at").toInstant(),
            rs.getObject("activated_by", UUID.class),
            rs.getTimestamp("updated_at").toInstant());

    private static final RowMapper<StockLedgerEntry> LEDGER_MAPPER = (rs, rowNum) -> new StockLedgerEntry(
            rs.getObject("id", UUID.class),
            rs.getObject("farm_id", UUID.class),
            rs.getObject("stock_item_id", UUID.class),
            StockItemKind.valueOf(rs.getString("item_kind")),
            rs.getObject("item_id", UUID.class),
            MovementType.valueOf(rs.getString("movement_type")),
            rs.getBigDecimal("quantity_delta"),
            rs.getBigDecimal("balance_after"),
            rs.getString("unit"),
            rs.getString("reason"),
            rs.getString("source_type"),
            rs.getObject("source_id", UUID.class),
            rs.getObject("actor_id", UUID.class),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public record CatalogMeta(String name, String unit, String status) {}

    public record MutationOutcome(StockItem item, boolean alertTriggered) {}

    public boolean isTracked(UUID farmId, StockItemKind kind, UUID itemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM inventory_stock_items
                    WHERE farm_id = ? AND item_kind = ? AND item_id = ?
                )
                """, Boolean.class, farmId, kind.name(), itemId));
    }

    public boolean hasConsumptionPosting(UUID farmId, MovementType movementType, UUID sourceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM stock_ledger_entries
                    WHERE farm_id = ? AND movement_type = ? AND source_id = ?
                )
                """, Boolean.class, farmId, movementType.name(), sourceId));
    }

    public MutationOutcome activate(
            UUID farmId,
            UUID actorId,
            StockItemKind kind,
            UUID itemId,
            BigDecimal openingBalance,
            BigDecimal lowStockThreshold,
            String reason) {
        CatalogMeta catalog = lockCatalogItem(farmId, kind, itemId);
        available("ACTIVE".equals(catalog.status()), "Inactive catalog item cannot activate stock tracking");
        available(!isTracked(farmId, kind, itemId), "Stock tracking is already active for this item");

        boolean alertActive = lowStockThreshold != null && openingBalance.compareTo(lowStockThreshold) <= 0;
        long alertEpoch = alertActive ? 1L : 0L;
        UUID stockItemId = UUID.randomUUID();
        Timestamp now = Timestamp.from(java.time.Instant.now());

        jdbc.update("""
                INSERT INTO inventory_stock_items(
                    id, farm_id, item_kind, item_id, unit, low_stock_threshold, on_hand_quantity,
                    low_stock_alert_active, low_stock_alert_epoch, version, activated_at, activated_by, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)
                """,
                stockItemId, farmId, kind.name(), itemId, catalog.unit(), lowStockThreshold, openingBalance,
                alertActive, alertEpoch, now, actorId, now);

        insertLedgerEntry(
                farmId, stockItemId, kind, itemId, MovementType.OPENING,
                openingBalance, openingBalance, catalog.unit(), cleanReason(reason),
                "MANUAL", null, actorId);

        return new MutationOutcome(getItem(farmId, kind, itemId), alertActive);
    }

    public MutationOutcome updateThreshold(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            Long expectedVersion,
            BigDecimal lowStockThreshold) {
        StockItem current = lockItem(farmId, kind, itemId);
        available(expectedVersion != null && expectedVersion.longValue() == current.version(),
                "Stock item version changed");

        boolean newAlertActive;
        long newAlertEpoch = current.lowStockAlertEpoch();
        boolean triggered = false;
        if (lowStockThreshold == null) {
            newAlertActive = false;
        } else if (current.onHandQuantity().compareTo(lowStockThreshold) <= 0) {
            newAlertActive = true;
            if (!current.lowStockAlertActive()) {
                newAlertEpoch = current.lowStockAlertEpoch() + 1;
                triggered = true;
            }
        } else {
            newAlertActive = false;
        }

        int updated = jdbc.update("""
                UPDATE inventory_stock_items
                SET low_stock_threshold = ?,
                    low_stock_alert_active = ?,
                    low_stock_alert_epoch = ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE farm_id = ? AND id = ? AND version = ?
                """,
                lowStockThreshold, newAlertActive, newAlertEpoch, farmId, current.id(), current.version());
        if (updated != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Stock item version changed");
        }
        return new MutationOutcome(getItem(farmId, kind, itemId), triggered);
    }

    public MutationOutcome applyManualMovement(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            Long expectedVersion,
            MovementType movementType,
            BigDecimal quantityDelta,
            String reason,
            UUID actorId) {
        return applyManualMovement(farmId, kind, itemId, expectedVersion, movementType,
                quantityDelta, reason, "MANUAL", null, actorId);
    }

    public MutationOutcome applyManualMovement(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            Long expectedVersion,
            MovementType movementType,
            BigDecimal quantityDelta,
            String reason,
            String sourceType,
            UUID sourceId,
            UUID actorId) {
        StockItem current = lockItem(farmId, kind, itemId);
        available(expectedVersion != null && expectedVersion.longValue() == current.version(),
                "Stock item version changed");
        String effectiveSourceType = sourceType == null ? "MANUAL" : sourceType;
        if (movementType == MovementType.PHYSICAL_RETURN && sourceId != null) {
            MovementType expectedIssue = kind == StockItemKind.FEED
                    ? MovementType.ISSUE_FEED
                    : MovementType.ISSUE_TREATMENT;
            var totals = jdbc.queryForMap("""
                    SELECT
                        COALESCE(SUM(CASE WHEN movement_type = ? THEN -quantity_delta ELSE 0 END), 0) AS total_issued,
                        COALESCE(SUM(CASE WHEN movement_type = 'PHYSICAL_RETURN' THEN quantity_delta ELSE 0 END), 0) AS total_returned
                    FROM stock_ledger_entries
                    WHERE farm_id = ? AND stock_item_id = ? AND source_type = ? AND source_id = ?
                    """, expectedIssue.name(), farmId, current.id(), effectiveSourceType, sourceId);
            BigDecimal totalIssued = (BigDecimal) totals.get("total_issued");
            BigDecimal totalReturned = (BigDecimal) totals.get("total_returned");
            available(totalIssued != null && totalIssued.signum() > 0,
                    "Referenced consumption movement was not debited from tracked stock");
            BigDecimal remainingReturnable = totalIssued.subtract(totalReturned == null ? BigDecimal.ZERO : totalReturned);
            available(quantityDelta.compareTo(remainingReturnable) <= 0,
                    "Physical return exceeds unreturned quantity for the referenced movement");
        }
        return mutateLockedRow(current, movementType, quantityDelta, cleanReason(reason),
                effectiveSourceType, sourceId, actorId);
    }

    public Optional<MutationOutcome> recordFeedReplacementIfTracked(
            UUID farmId,
            UUID feedTypeId,
            BigDecimal replacementQuantity,
            UUID predecessorId,
            UUID replacementLogId,
            UUID actorId) {
        Optional<StockItem> locked = findLockedItem(farmId, StockItemKind.FEED, feedTypeId);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        valid(replacementQuantity != null && replacementQuantity.signum() > 0,
                "Consumed quantity must be greater than zero");

        List<UUID> chainIds = new ArrayList<>();
        java.time.Instant earliestCreatedAt = null;
        var chainRows = jdbc.queryForList("""
                WITH RECURSIVE chain AS (
                    SELECT id, predecessor_id, created_at
                    FROM daily_feed_logs
                    WHERE farm_id = ? AND id = ?
                    UNION ALL
                    SELECT p.id, p.predecessor_id, p.created_at
                    FROM daily_feed_logs p
                    JOIN chain c ON c.predecessor_id = p.id
                    WHERE p.farm_id = ?
                )
                SELECT id, created_at FROM chain
                """, farmId, predecessorId, farmId);
        for (var row : chainRows) {
            chainIds.add((UUID) row.get("id"));
            Timestamp ts = (Timestamp) row.get("created_at");
            if (ts != null) {
                java.time.Instant createdAt = ts.toInstant();
                if (earliestCreatedAt == null || createdAt.isBefore(earliestCreatedAt)) {
                    earliestCreatedAt = createdAt;
                }
            }
        }
        if (chainIds.isEmpty()) {
            chainIds.add(predecessorId);
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(chainIds.size(), "?"));
        List<Object> params = new ArrayList<>(2 + chainIds.size());
        params.add(farmId);
        params.add(locked.get().id());
        params.addAll(chainIds);
        var ledgerSummary = jdbc.queryForMap("""
                SELECT
                    COUNT(*) FILTER (WHERE movement_type = 'ISSUE_FEED') AS issue_count,
                    COALESCE(SUM(CASE
                        WHEN movement_type IN ('ISSUE_FEED', 'PHYSICAL_RETURN') THEN -quantity_delta
                        ELSE 0
                    END), 0) AS net_issued
                FROM stock_ledger_entries
                WHERE farm_id = ? AND stock_item_id = ? AND source_type = 'DAILY_FEED_LOG'
                  AND source_id IN (""" + placeholders + ")",
                params.toArray());

        long priorIssueCount = ((Number) ledgerSummary.get("issue_count")).longValue();
        BigDecimal netPriorIssued = (BigDecimal) ledgerSummary.get("net_issued");
        if (netPriorIssued == null) {
            netPriorIssued = BigDecimal.ZERO;
        }
        // Pre-cutover feed logs remain untracked even if replaced after stock activation.
        if (priorIssueCount == 0 && earliestCreatedAt != null && earliestCreatedAt.isBefore(locked.get().activatedAt())) {
            return Optional.empty();
        }
        BigDecimal additionalDebit = replacementQuantity.subtract(netPriorIssued);
        if (additionalDebit.signum() <= 0) {
            return Optional.empty();
        }
        return Optional.of(mutateLockedRow(
                locked.get(), MovementType.ISSUE_FEED, additionalDebit.negate(), null,
                "DAILY_FEED_LOG", replacementLogId, actorId));
    }

    public Optional<MutationOutcome> recordConsumptionIfTracked(
            UUID farmId,
            StockItemKind kind,
            UUID itemId,
            MovementType movementType,
            BigDecimal quantityUsed,
            String sourceType,
            UUID sourceId,
            UUID actorId) {
        Optional<StockItem> locked = findLockedItem(farmId, kind, itemId);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        valid(quantityUsed != null && quantityUsed.signum() > 0, "Consumed quantity must be greater than zero");
        return Optional.of(mutateLockedRow(
                locked.get(), movementType, quantityUsed.negate(), null, sourceType, sourceId, actorId));
    }

    public StockItem getItem(UUID farmId, StockItemKind kind, UUID itemId) {
        return jdbc.query(
                STOCK_SELECT + " WHERE s.farm_id = ? AND s.item_kind = ? AND s.item_id = ?",
                STOCK_ITEM_MAPPER,
                farmId, kind.name(), itemId)
                .stream()
                .findFirst()
                .orElseThrow(OperationsNotFoundException::new);
    }

    public StockItem getItemByAnyId(UUID farmId, UUID idOrItemId) {
        return jdbc.query(
                STOCK_SELECT + " WHERE s.farm_id = ? AND (s.id = ? OR s.item_id = ?)",
                STOCK_ITEM_MAPPER,
                farmId, idOrItemId, idOrItemId)
                .stream()
                .findFirst()
                .orElseThrow(OperationsNotFoundException::new);
    }

    public PageResponse<StockItem> listItems(
            UUID farmId,
            StockItemKind kindFilter,
            Boolean lowStockOnly,
            String search,
            int page,
            int size) {
        StringBuilder where = new StringBuilder(" WHERE s.farm_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(farmId);

        if (kindFilter != null) {
            where.append(" AND s.item_kind = ?");
            args.add(kindFilter.name());
        }
        if (Boolean.TRUE.equals(lowStockOnly)) {
            where.append(" AND s.low_stock_threshold IS NOT NULL AND s.on_hand_quantity <= s.low_stock_threshold");
        }
        if (search != null && !search.isBlank()) {
            String term = "%" + escapeLike(search.trim().toLowerCase(Locale.ROOT)) + "%";
            where.append(" AND (lower(COALESCE(ft.name, med.name, '')) LIKE ? ESCAPE '\\' OR lower(s.item_kind) LIKE ? ESCAPE '\\')");
            args.add(term);
            args.add(term);
        }

        String countSql = """
                SELECT COUNT(*)
                FROM inventory_stock_items s
                LEFT JOIN feed_types ft ON s.item_kind = 'FEED' AND ft.farm_id = s.farm_id AND ft.id = s.item_id
                LEFT JOIN medications med ON s.item_kind = 'MEDICATION' AND med.farm_id = s.farm_id AND med.id = s.item_id
                """ + where;
        Long total = jdbc.queryForObject(countSql, Long.class, args.toArray());
        long totalElements = total == null ? 0L : total;

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<StockItem> content = jdbc.query(
                STOCK_SELECT + where + " ORDER BY s.item_kind ASC, item_name ASC, s.id ASC LIMIT ? OFFSET ?",
                STOCK_ITEM_MAPPER,
                pageArgs.toArray());
        return PageResponse.of(content, page, size, totalElements);
    }

    public PageResponse<StockLedgerEntry> listLedger(UUID farmId, StockItemKind kind, UUID itemId, int page, int size) {
        StockItem item = getItem(farmId, kind, itemId);
        return listLedgerForStockItem(farmId, item.id(), page, size);
    }

    public PageResponse<StockLedgerEntry> listLedgerByAnyId(UUID farmId, UUID idOrItemId, int page, int size) {
        StockItem item = getItemByAnyId(farmId, idOrItemId);
        return listLedgerForStockItem(farmId, item.id(), page, size);
    }

    private PageResponse<StockLedgerEntry> listLedgerForStockItem(UUID farmId, UUID stockItemId, int page, int size) {
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM stock_ledger_entries
                WHERE farm_id = ? AND stock_item_id = ?
                """, Long.class, farmId, stockItemId);
        long totalElements = total == null ? 0L : total;
        List<StockLedgerEntry> content = jdbc.query("""
                SELECT id, farm_id, stock_item_id, item_kind, item_id, movement_type, quantity_delta,
                       balance_after, unit, reason, source_type, source_id, actor_id, created_at
                FROM stock_ledger_entries
                WHERE farm_id = ? AND stock_item_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, LEDGER_MAPPER, farmId, stockItemId, size, (long) page * size);
        return PageResponse.of(content, page, size, totalElements);
    }

    private CatalogMeta lockCatalogItem(UUID farmId, StockItemKind kind, UUID itemId) {
        String sql = switch (kind) {
            case FEED -> "SELECT name, unit, status FROM feed_types WHERE farm_id = ? AND id = ? FOR UPDATE";
            case MEDICATION -> "SELECT name, unit, status FROM medications WHERE farm_id = ? AND id = ? FOR UPDATE";
        };
        return jdbc.query(sql, (rs, rowNum) -> new CatalogMeta(
                rs.getString("name"), rs.getString("unit"), rs.getString("status")), farmId, itemId)
                .stream()
                .findFirst()
                .orElseThrow(OperationsNotFoundException::new);
    }

    private StockItem lockItem(UUID farmId, StockItemKind kind, UUID itemId) {
        return findLockedItem(farmId, kind, itemId).orElseThrow(OperationsNotFoundException::new);
    }

    private Optional<StockItem> findLockedItem(UUID farmId, StockItemKind kind, UUID itemId) {
        return jdbc.query(
                STOCK_SELECT + " WHERE s.farm_id = ? AND s.item_kind = ? AND s.item_id = ? FOR UPDATE OF s",
                STOCK_ITEM_MAPPER,
                farmId, kind.name(), itemId)
                .stream()
                .findFirst();
    }

    private MutationOutcome mutateLockedRow(
            StockItem row,
            MovementType movementType,
            BigDecimal delta,
            String reason,
            String sourceType,
            UUID sourceId,
            UUID actorId) {
        BigDecimal newBalance = row.onHandQuantity().add(delta);
        if (newBalance.signum() < 0) {
            throw new AppException(ErrorCode.CONFLICT,
                    "Insufficient stock on hand for " + row.itemName());
        }

        boolean newAlertActive;
        long newAlertEpoch = row.lowStockAlertEpoch();
        boolean triggered = false;
        BigDecimal threshold = row.lowStockThreshold();
        if (threshold == null) {
            newAlertActive = false;
        } else if (newBalance.compareTo(threshold) <= 0) {
            newAlertActive = true;
            if (!row.lowStockAlertActive()) {
                newAlertEpoch = row.lowStockAlertEpoch() + 1;
                triggered = true;
            }
        } else {
            newAlertActive = false;
        }

        int updated = jdbc.update("""
                UPDATE inventory_stock_items
                SET on_hand_quantity = ?,
                    low_stock_alert_active = ?,
                    low_stock_alert_epoch = ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE farm_id = ? AND id = ? AND version = ?
                """,
                newBalance, newAlertActive, newAlertEpoch, row.farmId(), row.id(), row.version());
        if (updated != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Stock item version changed");
        }

        insertLedgerEntry(
                row.farmId(), row.id(), row.itemKind(), row.itemId(), movementType,
                delta, newBalance, row.unit(), reason, sourceType, sourceId, actorId);

        return new MutationOutcome(getItem(row.farmId(), row.itemKind(), row.itemId()), triggered);
    }

    private void insertLedgerEntry(
            UUID farmId,
            UUID stockItemId,
            StockItemKind kind,
            UUID itemId,
            MovementType movementType,
            BigDecimal quantityDelta,
            BigDecimal balanceAfter,
            String unit,
            String reason,
            String sourceType,
            UUID sourceId,
            UUID actorId) {
        jdbc.update("""
                INSERT INTO stock_ledger_entries(
                    id, farm_id, stock_item_id, item_kind, item_id, movement_type,
                    quantity_delta, balance_after, unit, reason, source_type, source_id, actor_id, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())
                """,
                UUID.randomUUID(), farmId, stockItemId, kind.name(), itemId, movementType.name(),
                quantityDelta, balanceAfter, unit, reason, sourceType, sourceId, actorId);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String cleanReason(String reason) {
        if (reason == null) {
            return null;
        }
        String trimmed = reason.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
