package com.smartcattle.core_service.domain.operations.inventory;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.Consumer;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ConsumerScope;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.LastReceipt;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.Movement;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRecord;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRequest;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class InventoryRepository {
    private final JdbcTemplate jdbc;

    /** An item's stock before the plans: on hand is null when it has no movement yet. */
    public record StockRow(ItemKind kind, UUID id, String name, String unit, BigDecimal kgPerUnit,
            BigDecimal referencePrice, BigDecimal onHand) {}

    private static final RowMapper<MovementRecord> MOVEMENT = (r, n) -> new MovementRecord(
            r.getObject("id", UUID.class), ItemKind.valueOf(r.getString("item_kind")), r.getObject("item_id", UUID.class),
            Movement.valueOf(r.getString("movement")), r.getBigDecimal("quantity"), r.getBigDecimal("unit_price"),
            r.getTimestamp("occurred_at").toLocalDateTime(), r.getString("note"), r.getObject("created_by", UUID.class),
            r.getTimestamp("created_at").toInstant());

    private static final String MOVEMENTS = """
            SELECT m.*, coalesce(m.feed_type_id, m.medication_id) AS item_id FROM inventory_movements m
            """;

    public boolean itemExists(UUID farm, ItemKind kind, UUID id) {
        String table = kind == ItemKind.FEED ? "feed_types" : "medications";
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM " + table + " WHERE farm_id=? AND id=?)", Boolean.class, farm, id));
    }

    public MovementRecord insert(UUID farm, UUID actor, MovementRequest r) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO inventory_movements(id,farm_id,item_kind,feed_type_id,medication_id,movement,quantity,unit_price,
                    occurred_at,note,created_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, id, farm, r.kind().name(), r.kind() == ItemKind.FEED ? r.itemId() : null,
                r.kind() == ItemKind.MEDICATION ? r.itemId() : null, r.movement().name(), r.quantity(), r.unitPrice(),
                Timestamp.valueOf(r.occurredAt()), r.note(), actor);
        return jdbc.queryForObject(MOVEMENTS + " WHERE m.farm_id=? AND m.id=?", MOVEMENT, farm, id);
    }

    /** One item's movements, newest first. */
    public PageResponse<MovementRecord> movements(UUID farm, ItemKind kind, UUID item, int page, int size) {
        String column = kind == ItemKind.FEED ? "feed_type_id" : "medication_id";
        return PageResponse.of(jdbc.query(MOVEMENTS + " WHERE m.farm_id=? AND m." + column
                        + "=? ORDER BY m.occurred_at DESC, m.created_at DESC, m.id LIMIT ? OFFSET ?",
                MOVEMENT, farm, item, size, (long) page * size), page, size,
                jdbc.queryForObject("SELECT count(*) FROM inventory_movements WHERE farm_id=? AND " + column + "=?",
                        Long.class, farm, item));
    }

    /**
     * Every active feed and medicine with its book (receipts − issues − losses). Feed also loses what active
     * feed logs consumed since its first movement, in its own unit: the log's quantity when the units match,
     * else its kilograms over the feed's kg per unit.
     */
    public List<StockRow> stock(UUID farm) {
        RowMapper<StockRow> row = (r, n) -> new StockRow(ItemKind.valueOf(r.getString("kind")), r.getObject("id", UUID.class),
                r.getString("name"), r.getString("unit"), r.getBigDecimal("kg_per_unit"), r.getBigDecimal("reference_price"),
                r.getBigDecimal("on_hand"));
        return jdbc.query("""
                WITH book AS (
                    SELECT coalesce(feed_type_id, medication_id) AS item, min(occurred_at) AS since,
                        sum(CASE movement WHEN 'RECEIPT' THEN quantity ELSE -quantity END) AS net
                    FROM inventory_movements WHERE farm_id=? GROUP BY 1
                ), fed AS (
                    SELECT l.feed_type_id AS item, sum(CASE
                        WHEN l.unit = f.unit THEN l.quantity
                        WHEN l.quantity_kg IS NOT NULL AND f.kg_per_unit IS NOT NULL THEN l.quantity_kg / f.kg_per_unit
                        ELSE l.quantity END) AS quantity
                    FROM daily_feed_logs l
                    JOIN feed_types f ON f.farm_id = l.farm_id AND f.id = l.feed_type_id
                    JOIN book b ON b.item = l.feed_type_id
                    WHERE l.farm_id=? AND l.status = 'ACTIVE' AND l.fed_at >= b.since
                    GROUP BY l.feed_type_id
                )
                SELECT 'FEED' AS kind, f.id, f.name, f.unit, f.kg_per_unit, f.reference_price,
                    b.net - coalesce(fed.quantity, 0) AS on_hand
                FROM feed_types f LEFT JOIN book b ON b.item = f.id LEFT JOIN fed ON fed.item = f.id
                WHERE f.farm_id=? AND f.status = 'ACTIVE'
                UNION ALL
                SELECT 'MEDICATION', m.id, m.name, m.unit, NULL, m.reference_price, b.net
                FROM medications m LEFT JOIN book b ON b.item = m.id
                WHERE m.farm_id=? AND m.status = 'ACTIVE'
                ORDER BY 1, 3
                """, row, farm, farm, farm, farm);
    }

    /** Per feed: the lots and barns whose daily feeding plans in force on the day draw on it, largest first. */
    public Map<UUID, List<Consumer>> consumers(UUID farm, LocalDate day) {
        Map<UUID, List<Consumer>> out = new HashMap<>();
        jdbc.query("""
                SELECT s.feed_type_id, s.production_batch_id IS NOT NULL AS lot,
                    coalesce(s.production_batch_id, s.barn_id) AS scope_id, coalesce(p.name, b.name) AS name,
                    sum(s.planned_quantity) AS quantity
                FROM feeding_schedules s
                LEFT JOIN barns b ON b.farm_id = s.farm_id AND b.id = s.barn_id
                LEFT JOIN production_batches p ON p.farm_id = s.farm_id AND p.id = s.production_batch_id
                WHERE s.farm_id=? AND s.frequency = 'DAILY' AND s.status IN ('PLANNED','IN_PROGRESS')
                    AND s.start_date <= ? AND (s.end_date IS NULL OR s.end_date >= ?)
                GROUP BY 1, 2, 3, 4
                ORDER BY quantity DESC, name
                """, (ResultSet r) -> {
            out.computeIfAbsent(r.getObject("feed_type_id", UUID.class), k -> new ArrayList<>()).add(new Consumer(
                    r.getBoolean("lot") ? ConsumerScope.LOT : ConsumerScope.BARN, r.getObject("scope_id", UUID.class),
                    r.getString("name"), r.getBigDecimal("quantity")));
        }, farm, day, day);
        return out;
    }

    /** Each item's latest receipt. */
    public Map<UUID, LastReceipt> lastReceipts(UUID farm) {
        Map<UUID, LastReceipt> out = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (coalesce(feed_type_id, medication_id))
                    coalesce(feed_type_id, medication_id) AS item, occurred_at, quantity
                FROM inventory_movements WHERE farm_id=? AND movement = 'RECEIPT'
                ORDER BY coalesce(feed_type_id, medication_id), occurred_at DESC, created_at DESC
                """, (ResultSet r) -> {
            out.put(r.getObject("item", UUID.class), receipt(r));
        }, farm);
        return out;
    }

    private static LastReceipt receipt(ResultSet r) throws SQLException {
        return new LastReceipt(r.getTimestamp("occurred_at").toLocalDateTime(), r.getBigDecimal("quantity"));
    }
}
