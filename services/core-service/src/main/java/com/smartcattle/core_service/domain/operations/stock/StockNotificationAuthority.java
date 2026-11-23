package com.smartcattle.core_service.domain.operations.stock;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class StockNotificationAuthority implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;

    public record Recipient(
            UUID userId,
            UUID membershipId,
            String revision,
            String itemKind,
            String itemName,
            BigDecimal onHandQuantity,
            BigDecimal lowStockThreshold,
            String unit) {}

    @Override
    public Set<Code> codes() {
        return Set.of(Code.LOW_STOCK);
    }

    public List<Recipient> recipients(UUID farmId, UUID stockItemId) {
        return jdbc.query("""
                SELECT m.user_id,
                       m.id,
                       s.low_stock_alert_epoch::text AS revision,
                       s.item_kind,
                       COALESCE(ft.name, med.name) AS item_name,
                       s.on_hand_quantity,
                       s.low_stock_threshold,
                       s.unit
                FROM inventory_stock_items s
                JOIN farms f ON f.id = s.farm_id AND f.status = 'ACTIVE'
                JOIN farm_memberships m ON m.farm_id = s.farm_id AND m.farm_role = 'FARM_OWNER' AND m.status = 'ACTIVE'
                JOIN users u ON u.id = m.user_id AND u.enabled = true
                LEFT JOIN feed_types ft ON s.item_kind = 'FEED' AND ft.farm_id = s.farm_id AND ft.id = s.item_id
                LEFT JOIN medications med ON s.item_kind = 'MEDICATION' AND med.farm_id = s.farm_id AND med.id = s.item_id
                WHERE s.farm_id = ?
                  AND s.id = ?
                  AND s.low_stock_alert_active = true
                  AND s.low_stock_threshold IS NOT NULL
                  AND COALESCE(ft.name, med.name) IS NOT NULL
                """,
                (row, index) -> new Recipient(
                        row.getObject("user_id", UUID.class),
                        row.getObject("id", UUID.class),
                        row.getString("revision"),
                        row.getString("item_kind"),
                        row.getString("item_name"),
                        row.getBigDecimal("on_hand_quantity"),
                        row.getBigDecimal("low_stock_threshold"),
                        row.getString("unit")),
                farmId, stockItemId);
    }

    @Override
    public boolean isCurrent(NotificationEvent event) {
        if (event.code() != Code.LOW_STOCK || event.actorUserId() != null) {
            return false;
        }
        return recipients(event.farmId(), event.resourceId()).stream().anyMatch(r ->
                r.userId().equals(event.recipientUserId())
                        && r.membershipId().equals(event.recipientMembershipId())
                        && r.revision().equals(event.revision())
                        && event.params().get("itemKind") instanceof String kind && kind.equals(r.itemKind())
                        && event.params().get("itemName") instanceof String
                        && event.params().get("unit") instanceof String unit && unit.equals(r.unit())
                        && event.params().get("threshold") instanceof String
                        && event.params().get("onHand") instanceof String);
    }

    public static Map<String, Object> params(Recipient recipient) {
        return Map.of(
                "itemKind", recipient.itemKind(),
                "itemName", recipient.itemName(),
                "onHand", recipient.onHandQuantity().stripTrailingZeros().toPlainString(),
                "threshold", recipient.lowStockThreshold().stripTrailingZeros().toPlainString(),
                "unit", recipient.unit());
    }
}
