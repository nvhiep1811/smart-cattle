package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.Movement;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRequest;
import com.smartcattle.core_service.domain.operations.inventory.InventoryRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Nhập kho as work: the owner orders one or more lines (an item, a quantity, a unit price); the worker counts each line
 * blind on its own number step (line n = the task's n-th number step) and photographs the receipt and the goods. On
 * hand-in each count is checked against its line; on acceptance each counted quantity is booked into the store at its
 * ordered price, once, and that price becomes the item's costing price.
 */
@Component
@RequiredArgsConstructor
public class StockReceipts {
    static final String TYPE = "stockin";
    static final int MAX_LINES = 20;
    private final JdbcTemplate jdbc;
    private final InventoryRepository inventory;

    public record Line(int line, ItemKind kind, UUID itemId, String itemName, String unit, BigDecimal quantity,
                       BigDecimal unitPrice, UUID movementId) {}

    public record LineRequest(ItemKind kind, UUID itemId, BigDecimal quantity, BigDecimal unitPrice) {}

    List<Line> lines(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT o.*, coalesce(f.name, m.name) AS item_name, coalesce(f.unit, m.unit) AS unit
                FROM stock_receipt_orders o
                LEFT JOIN feed_types f ON o.item_kind = 'FEED' AND f.farm_id = o.farm_id AND f.id = o.item_id
                LEFT JOIN medications m ON o.item_kind = 'MEDICATION' AND m.farm_id = o.farm_id AND m.id = o.item_id
                WHERE o.farm_id = ? AND o.work_task_id = ? ORDER BY o.line_no
                """, (r, n) -> new Line(r.getInt("line_no"), ItemKind.valueOf(r.getString("item_kind")),
                r.getObject("item_id", UUID.class), r.getString("item_name"), r.getString("unit"),
                r.getBigDecimal("ordered_quantity"), r.getBigDecimal("unit_price"), r.getObject("movement_id", UUID.class)),
                farm, task);
    }

    /** The owner sets (or replaces, until anything is booked) what a Nhập kho task receives. */
    List<Line> put(UUID farm, UUID task, List<LineRequest> lines) {
        String type = jdbc.query("SELECT task_type FROM work_task_specs WHERE farm_id=? AND work_task_id=?",
                (r, n) -> r.getString(1), farm, task).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
        if (!TYPE.equals(type)) throw new AppException(ErrorCode.INVALID_INPUT, "Only a Nhập kho task receives stock");
        if (lines.isEmpty() || lines.size() > MAX_LINES)
            throw new AppException(ErrorCode.INVALID_INPUT, "A receipt has 1 to " + MAX_LINES + " lines");
        var seen = new HashSet<UUID>();
        for (var l : lines) {
            if (!seen.add(l.itemId())) throw new AppException(ErrorCode.INVALID_INPUT, "Each item once per receipt");
            if (!inventory.itemExists(farm, l.kind(), l.itemId()))
                throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
        }
        if (lines(farm, task).stream().anyMatch(l -> l.movementId() != null))
            throw new AppException(ErrorCode.CONFLICT, "This receipt is already in the store");
        jdbc.update("DELETE FROM stock_receipt_orders WHERE farm_id=? AND work_task_id=?", farm, task);
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            jdbc.update("""
                    INSERT INTO stock_receipt_orders(work_task_id,farm_id,line_no,item_kind,item_id,ordered_quantity,unit_price)
                    VALUES (?,?,?,?,?,?,?)
                    """, task, farm, i, l.kind().name(), l.itemId(), l.quantity(), l.unitPrice());
        }
        return lines(farm, task);
    }

    /** The worker's count of each line against its order: equal PASS, otherwise WARN for the owner. */
    List<Check> check(UUID farm, UUID task, Spec spec) {
        var counts = counts(spec);
        var checks = new ArrayList<Check>();
        for (var l : lines(farm, task)) {
            BigDecimal counted = l.line() < counts.size() ? counts.get(l.line()) : null;
            if (counted == null) continue;
            boolean same = counted.compareTo(l.quantity()) == 0;
            checks.add(new Check("RECEIPT", same ? "PASS" : "WARN", l.itemName() + ": đếm " + plain(counted) + " "
                    + l.unit() + ", đặt " + plain(l.quantity()) + " " + l.unit()));
        }
        return checks;
    }

    /** Accepted: each counted line into the store at its ordered price, once; that price is costed from now on. */
    void accepted(UUID farm, UUID task, Spec spec, LocalDateTime handedInAt, UUID owner) {
        var counts = counts(spec);
        for (var l : lines(farm, task)) {
            BigDecimal counted = l.line() < counts.size() ? counts.get(l.line()) : null;
            if (l.movementId() != null || counted == null || counted.signum() <= 0) continue;
            var movement = inventory.insert(farm, owner, new MovementRequest(l.kind(), l.itemId(), Movement.RECEIPT,
                    counted, l.unitPrice(), handedInAt, "Theo việc nhập kho đã duyệt"));
            jdbc.update("UPDATE stock_receipt_orders SET movement_id=?, updated_at=now() WHERE farm_id=? AND work_task_id=? AND line_no=?",
                    movement.id(), farm, task, l.line());
            jdbc.update(l.kind() == ItemKind.FEED
                            ? "UPDATE feed_types SET reference_price=?, updated_at=now() WHERE farm_id=? AND id=?"
                            : "UPDATE medications SET reference_price=?, updated_at=now() WHERE farm_id=? AND id=?",
                    l.unitPrice(), farm, l.itemId());
        }
    }

    /** The numbers handed in on the task's number steps, in step order (null where a step was left empty). */
    private static List<BigDecimal> counts(Spec spec) {
        Map<Integer, Object> sent = spec.submitted().stream()
                .collect(Collectors.toMap(Submitted::index, Submitted::value, (a, b) -> b));
        var counts = new ArrayList<BigDecimal>();
        for (int i = 0; i < spec.evidence().size(); i++)
            if (spec.evidence().get(i).kind().equals("num"))
                counts.add(sent.get(i) instanceof Number n ? new BigDecimal(n.toString()) : null);
        return counts;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
