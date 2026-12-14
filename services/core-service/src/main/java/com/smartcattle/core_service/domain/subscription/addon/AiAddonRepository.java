package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonLotDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonOrderDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonSkuDto;
import com.smartcattle.core_service.domain.subscription.usage.AiAddonFallbackAllocator;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence for VISION-only AI add-on SKUs, separate add-on orders (High 04),
 * credit lots (earliest-expiring first), ledger, and P5 fallback allocation.
 */
@Repository
@RequiredArgsConstructor
public class AiAddonRepository implements AiAddonFallbackAllocator {
    private final JdbcTemplate jdbc;

    @Override
    public long remainingBalance(UUID owner, AiMeter meter, Instant now) {
        if (owner == null || meter != AiMeter.VISION || now == null) {
            return 0L;
        }
        Long balance = jdbc.queryForObject("""
                SELECT COALESCE(SUM(remaining_credits - reserved_credits), 0)
                FROM owner_ai_addon_lots
                WHERE owner_user_id = ? AND meter = 'VISION'
                  AND expires_at > ? AND remaining_credits > reserved_credits
                """, Long.class, owner, Timestamp.from(now));
        return balance == null ? 0L : balance;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> tryReserveOne(UUID operationId, UUID owner, AiMeter meter, Instant now) {
        if (owner == null || meter != AiMeter.VISION || now == null) {
            return Optional.empty();
        }
        List<UUID> candidateLots = jdbc.query("""
                SELECT id FROM owner_ai_addon_lots
                WHERE owner_user_id = ? AND meter = 'VISION'
                  AND expires_at > ? AND remaining_credits > reserved_credits
                ORDER BY expires_at ASC, id ASC
                LIMIT 1
                FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), owner, Timestamp.from(now));
        if (candidateLots.isEmpty()) {
            return Optional.empty();
        }
        UUID lotId = candidateLots.getFirst();
        int updated = jdbc.update("""
                UPDATE owner_ai_addon_lots
                SET reserved_credits = reserved_credits + 1
                WHERE id = ? AND remaining_credits > reserved_credits
                """, lotId);
        if (updated != 1) {
            return Optional.empty();
        }
        jdbc.update("""
                INSERT INTO owner_ai_operation_allocations(
                    id, recorded_operation_id, operation_id, owner_user_id, meter, source, window_id, addon_lot_id, state)
                VALUES (?, ?, ?, ?, 'VISION', 'ADDON_LOT', NULL, ?, 'RESERVED')
                """, UUID.randomUUID(), operationId, operationId, owner, lotId);
        jdbc.update("""
                INSERT INTO owner_ai_addon_ledger(id, lot_id, owner_user_id, operation_id, event_type, delta, created_at)
                VALUES (?, ?, ?, ?, 'RESERVE', -1, ?)
                """, UUID.randomUUID(), lotId, owner, operationId, Timestamp.from(now));
        return Optional.of(lotId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void commitIfAddon(UUID operationId, Instant now) {
        var alloc = lockAddonAllocation(operationId).orElse(null);
        if (alloc == null) return;
        int updatedAlloc = jdbc.update("""
                UPDATE owner_ai_operation_allocations
                SET state = 'COMMITTED', settled_at = ?
                WHERE id = ? AND state = 'RESERVED'
                """, Timestamp.from(now), alloc.id());
        if (updatedAlloc != 1) return;
        int updatedLot = jdbc.update("""
                UPDATE owner_ai_addon_lots
                SET remaining_credits = remaining_credits - 1,
                    reserved_credits = reserved_credits - 1
                WHERE id = ? AND reserved_credits >= 1 AND remaining_credits >= 1
                """, alloc.lotId());
        if (updatedLot != 1) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        jdbc.update("""
                INSERT INTO owner_ai_addon_ledger(id, lot_id, owner_user_id, operation_id, event_type, delta, created_at)
                VALUES (?, ?, ?, ?, 'CONSUME', -1, ?)
                """, UUID.randomUUID(), alloc.lotId(), alloc.ownerId(), operationId, Timestamp.from(now));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseIfAddon(UUID operationId, Instant now) {
        var alloc = lockAddonAllocation(operationId).orElse(null);
        if (alloc == null) return;
        int updatedAlloc = jdbc.update("""
                UPDATE owner_ai_operation_allocations
                SET state = 'RELEASED', settled_at = ?
                WHERE id = ? AND state = 'RESERVED'
                """, Timestamp.from(now), alloc.id());
        if (updatedAlloc != 1) return;
        int updatedLot = jdbc.update("""
                UPDATE owner_ai_addon_lots
                SET reserved_credits = reserved_credits - 1
                WHERE id = ? AND reserved_credits >= 1
                """, alloc.lotId());
        if (updatedLot != 1) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        jdbc.update("""
                INSERT INTO owner_ai_addon_ledger(id, lot_id, owner_user_id, operation_id, event_type, delta, created_at)
                VALUES (?, ?, ?, ?, 'RELEASE', 1, ?)
                """, UUID.randomUUID(), alloc.lotId(), alloc.ownerId(), operationId, Timestamp.from(now));
    }

    public List<AiAddonSkuDto> listAllSkus() {
        return jdbc.query("""
                SELECT id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision
                FROM ai_addon_skus
                ORDER BY credits ASC, code ASC
                """, this::mapSku);
    }

    public List<AiAddonSkuDto> listActiveSkus() {
        return jdbc.query("""
                SELECT id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision
                FROM ai_addon_skus
                WHERE status = 'ACTIVE' AND meter = 'VISION'
                ORDER BY credits ASC, code ASC
                """, this::mapSku);
    }

    public Optional<AiAddonSkuDto> findSkuById(UUID skuId) {
        return jdbc.query("""
                SELECT id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision
                FROM ai_addon_skus WHERE id = ?
                """, this::mapSku, skuId).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AiAddonSkuDto createSku(UUID actorId, String code, String name, long credits, long priceVnd, int validityDays, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai_addon_skus(id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision)
                VALUES (?, ?, ?, 'VISION', ?, ?, 'VND', ?, ?, 1)
                """, id, code, name, credits, priceVnd, validityDays, status);
        AiAddonSkuDto created = findSkuById(id).orElseThrow();
        insertAudit(id, actorId, "CREATE", null, skuSnapshotJson(created));
        return created;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AiAddonSkuDto updateSku(UUID skuId, UUID actorId, String name, long credits, long priceVnd,
            int validityDays, String status, long expectedRevision) {
        AiAddonSkuDto before = findSkuById(skuId)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
        int updated = jdbc.update("""
                UPDATE ai_addon_skus
                SET name = ?, credits = ?, price_vnd = ?, validity_days = ?, status = ?,
                    revision = revision + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND revision = ?
                """, name, credits, priceVnd, validityDays, status, skuId, expectedRevision);
        if (updated != 1) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        AiAddonSkuDto after = findSkuById(skuId).orElseThrow();
        insertAudit(skuId, actorId, "UPDATE", skuSnapshotJson(before), skuSnapshotJson(after));
        return after;
    }

    public Optional<AiAddonOrderDto> findOrderByIdempotency(UUID farmId, UUID actorId, String idempotencyKey) {
        return jdbc.query("""
                SELECT id, farm_id, owner_user_id, sku_id, sku_code, sku_revision, meter, credits,
                       amount_vnd, currency, validity_days, status, created_at, expires_at, settled_at
                FROM ai_addon_orders
                WHERE farm_id = ? AND actor_id = ? AND idempotency_key = ?
                """, this::mapOrder, farmId, actorId, idempotencyKey).stream().findFirst();
    }

    public Optional<AiAddonOrderDto> findOrderById(UUID orderId, boolean forUpdate) {
        return jdbc.query("""
                SELECT id, farm_id, owner_user_id, sku_id, sku_code, sku_revision, meter, credits,
                       amount_vnd, currency, validity_days, status, created_at, expires_at, settled_at
                FROM ai_addon_orders
                WHERE id = ?
                """ + (forUpdate ? " FOR UPDATE" : ""), this::mapOrder, orderId).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AiAddonOrderDto insertPreparedOrder(UUID farmId, UUID ownerId, UUID actorId, String idempotencyKey,
            AiAddonSkuDto sku, Instant now, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO ai_addon_orders(id, farm_id, owner_user_id, actor_id, idempotency_key,
                    sku_id, sku_code, sku_revision, meter, credits, amount_vnd, currency, validity_days,
                    status, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'VISION', ?, ?, 'VND', ?, 'PREPARED', ?, ?)
                ON CONFLICT (farm_id, actor_id, idempotency_key) DO NOTHING
                """, id, farmId, ownerId, actorId, idempotencyKey,
                sku.id(), sku.code(), sku.revision(), sku.credits(), sku.priceVnd(), sku.validityDays(),
                Timestamp.from(now), Timestamp.from(expiresAt));
        if (inserted == 0) {
            // A separate statement sees the winner after ON CONFLICT waits for its commit.
            return findOrderByIdempotency(farmId, actorId, idempotencyKey)
                    .filter(order -> ownerId.equals(order.ownerUserId()) && sku.id().equals(order.skuId())
                            && sku.revision() == order.skuRevision())
                    .orElseThrow(() -> new AppException(ErrorCode.CONFLICT));
        }
        return findOrderById(id, false).orElseThrow();
    }

    /**
     * Idempotently marks an add-on order as PAID and grants a standalone credit lot
     * expiring at {@code paidAt + validityDays}. Never extends older lots and never touches owner_plan_terms.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AiAddonLotDto> settlePaidOrder(UUID orderId, String providerChannel, String providerReference, Instant paidAt) {
        AiAddonOrderDto order = findOrderById(orderId, true)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
        if ("PAID".equals(order.status())) {
            return findLotBySourceOrder(orderId);
        }
        if ("CANCELLED".equals(order.status()) || "EXPIRED".equals(order.status())) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        jdbc.update("""
                UPDATE ai_addon_orders
                SET status = 'PAID',
                    provider_channel = COALESCE(?, provider_channel),
                    provider_reference = COALESCE(?, provider_reference),
                    settled_at = ?
                WHERE id = ? AND status IN ('PREPARED', 'PENDING')
                """, providerChannel, providerReference, Timestamp.from(paidAt), orderId);

        UUID lotId = UUID.randomUUID();
        Instant lotExpiresAt = paidAt.plus(order.validityDays(), ChronoUnit.DAYS);
        int inserted = jdbc.update("""
                INSERT INTO owner_ai_addon_lots(id, owner_user_id, meter, source_order_id,
                    initial_credits, remaining_credits, reserved_credits, granted_at, expires_at)
                VALUES (?, ?, 'VISION', ?, ?, ?, 0, ?, ?)
                ON CONFLICT (source_order_id) DO NOTHING
                """, lotId, order.ownerUserId(), orderId, order.credits(), order.credits(),
                Timestamp.from(paidAt), Timestamp.from(lotExpiresAt));
        if (inserted == 1) {
            jdbc.update("""
                    INSERT INTO owner_ai_addon_ledger(id, lot_id, owner_user_id, operation_id, event_type, delta, created_at)
                    VALUES (?, ?, ?, NULL, 'GRANT', ?, ?)
                    """, UUID.randomUUID(), lotId, order.ownerUserId(), order.credits(), Timestamp.from(paidAt));
        }
        return findLotBySourceOrder(orderId);
    }

    public List<AiAddonLotDto> listActiveLots(UUID ownerId, Instant now) {
        return jdbc.query("""
                SELECT id, source_order_id, meter, initial_credits, remaining_credits, reserved_credits, granted_at, expires_at
                FROM owner_ai_addon_lots
                WHERE owner_user_id = ? AND meter = 'VISION' AND expires_at > ? AND remaining_credits > 0
                ORDER BY expires_at ASC, id ASC
                """, this::mapLot, ownerId, Timestamp.from(now));
    }

    public Optional<AiAddonLotDto> findLotBySourceOrder(UUID orderId) {
        return jdbc.query("""
                SELECT id, source_order_id, meter, initial_credits, remaining_credits, reserved_credits, granted_at, expires_at
                FROM owner_ai_addon_lots
                WHERE source_order_id = ?
                """, this::mapLot, orderId).stream().findFirst();
    }

    private record LockedAddonAllocation(UUID id, UUID ownerId, UUID lotId) {}

    private Optional<LockedAddonAllocation> lockAddonAllocation(UUID operationId) {
        return jdbc.query("""
                SELECT id, owner_user_id, addon_lot_id
                FROM owner_ai_operation_allocations
                WHERE operation_id = ? AND source = 'ADDON_LOT' AND state = 'RESERVED' AND addon_lot_id IS NOT NULL
                FOR UPDATE
                """, (rs, row) -> new LockedAddonAllocation(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                rs.getObject("addon_lot_id", UUID.class)), operationId).stream().findFirst();
    }

    private void insertAudit(UUID skuId, UUID actorId, String action, String previousJson, String newJson) {
        jdbc.update("""
                INSERT INTO ai_addon_sku_audit_logs(id, sku_id, actor_user_id, action, previous_snapshot, new_snapshot)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb)
                """, UUID.randomUUID(), skuId, actorId, action, previousJson, newJson);
    }

    private static String skuSnapshotJson(AiAddonSkuDto sku) {
        return "{\"code\":\"" + escape(sku.code()) + "\",\"name\":\"" + escape(sku.name())
                + "\",\"meter\":\"" + sku.meter().name() + "\",\"credits\":" + sku.credits()
                + ",\"priceVnd\":" + sku.priceVnd() + ",\"validityDays\":" + sku.validityDays()
                + ",\"status\":\"" + sku.status() + "\",\"revision\":" + sku.revision() + "}";
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private AiAddonSkuDto mapSku(ResultSet rs, int rowNum) throws SQLException {
        return new AiAddonSkuDto(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getLong("credits"),
                rs.getLong("price_vnd"),
                rs.getString("currency"),
                rs.getInt("validity_days"),
                rs.getString("status"),
                rs.getLong("revision"));
    }

    private AiAddonOrderDto mapOrder(ResultSet rs, int rowNum) throws SQLException {
        Timestamp settled = rs.getTimestamp("settled_at");
        return new AiAddonOrderDto(
                rs.getObject("id", UUID.class),
                rs.getObject("farm_id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                rs.getObject("sku_id", UUID.class),
                rs.getString("sku_code"),
                rs.getLong("sku_revision"),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getLong("credits"),
                rs.getLong("amount_vnd"),
                rs.getString("currency"),
                rs.getInt("validity_days"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                settled == null ? null : settled.toInstant());
    }

    private AiAddonLotDto mapLot(ResultSet rs, int rowNum) throws SQLException {
        long remaining = rs.getLong("remaining_credits");
        long reserved = rs.getLong("reserved_credits");
        return new AiAddonLotDto(
                rs.getObject("id", UUID.class),
                rs.getObject("source_order_id", UUID.class),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getLong("initial_credits"),
                remaining,
                reserved,
                Math.max(0L, remaining - reserved),
                rs.getTimestamp("granted_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant());
    }
}
