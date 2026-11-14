package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** One statement for all complete rows and count; no per-order queries or inferred receipts. */
@Repository
@RequiredArgsConstructor
public class PaymentHistoryRepository {
    private final JdbcTemplate jdbc;

    private static final String SOURCES = """
            WITH scoped_orders AS (
                SELECT id,farm_id,plan_id,plan_version,operation,offer
                FROM subscription_orders WHERE farm_id=?
            ), credit_sources AS (
                SELECT j.id,j.farm_id,j.kind,j.delta_vnd,j.created_at,
                    coalesce(j.source_term_id,original.source_term_id) AS source_term_id,
                    coalesce(j.reservation_id,original.reservation_id) AS reservation_id,
                    coalesce(j.adjustment_quote_id,original.adjustment_quote_id) AS adjustment_quote_id,
                    coalesce(j.payment_resolution_id,original.payment_resolution_id) AS payment_resolution_id
                FROM subscription_credit_journal j
                LEFT JOIN subscription_credit_journal original ON original.id=j.reverses_entry_id
                    AND original.farm_id=j.farm_id
                WHERE j.farm_id=?
            ), history AS (
                SELECT 'payment:'||e.id AS id,'PROVIDER_PAYMENT' AS kind,e.state AS status,
                    coalesce(r.state,er.state) AS resolution_state,e.received_at AS recorded_at,e.amount,e.currency,
                    o.id AS order_id,o.plan_id,o.plan_version,o.offer->>'code' AS plan_code,
                    o.offer->>'name' AS plan_name,o.operation
                FROM scoped_orders o
                JOIN subscription_payment_events e ON e.subscription_order_id=o.id
                LEFT JOIN subscription_payment_resolutions r ON r.payment_event_id=e.id
                    AND r.order_id=o.id AND r.farm_id=o.farm_id
                LEFT JOIN LATERAL (
                    SELECT a.state FROM subscription_payment_event_resolution_actions a
                    WHERE a.payment_event_id=e.id AND a.order_id=o.id AND a.farm_id=o.farm_id
                    ORDER BY a.version DESC LIMIT 1
                ) er ON true
                UNION ALL
                SELECT 'refund:'||r.id||':2','MANUAL_REFUND','RECORDED',NULL::text,
                    a.recorded_at,-a.paid_amount_vnd,r.currency,o.id,o.plan_id,o.plan_version,
                    o.offer->>'code',o.offer->>'name',o.operation
                FROM scoped_orders o
                JOIN subscription_payment_resolutions r ON r.order_id=o.id AND r.farm_id=o.farm_id
                JOIN subscription_payment_resolution_actions a ON a.resolution_id=r.id AND a.farm_id=r.farm_id
                WHERE a.step=2 AND a.outcome='REFUND_RECORDED'
                UNION ALL
                SELECT 'event-refund:'||a.id,'MANUAL_REFUND','RECORDED',NULL::text,
                    a.recorded_at,-a.amount_vnd,a.currency,o.id,o.plan_id,o.plan_version,
                    o.offer->>'code',o.offer->>'name',o.operation
                FROM scoped_orders o
                JOIN subscription_payment_event_resolution_actions a ON a.order_id=o.id AND a.farm_id=o.farm_id
                WHERE a.state='REFUND_RECORDED'
                UNION ALL
                SELECT 'credit:'||c.id,'CREDIT_'||c.kind,'RECORDED',NULL::text,
                    c.created_at,c.delta_vnd,'VND',o.id,
                    coalesce(o.plan_id,q.target_plan_id,t.service_plan_id),
                    coalesce(o.plan_version,q.target_plan_version),
                    coalesce(o.offer->>'code',q.target_offer->>'code'),
                    coalesce(o.offer->>'name',q.target_offer->>'name'),
                    coalesce(o.operation,CASE WHEN q.id IS NOT NULL THEN 'UPGRADE' END)
                FROM credit_sources c
                LEFT JOIN farm_entitlement_terms t ON t.id=c.source_term_id AND t.farm_id=c.farm_id
                LEFT JOIN subscription_upgrade_quotes q ON q.id=coalesce(c.reservation_id,c.adjustment_quote_id)
                    AND q.farm_id=c.farm_id
                LEFT JOIN subscription_payment_resolutions r ON r.id=c.payment_resolution_id AND r.farm_id=c.farm_id
                LEFT JOIN scoped_orders o ON o.id=coalesce(t.source_order_id,q.checkout_order_id,r.order_id)
            ), filtered AS (
                SELECT * FROM history WHERE true
            """;

    public PageResponse<PaymentHistoryDto> list(UUID farm, int page, int size, Instant from, Instant to,
            Status status, Kind kind) {
        List<Object> args = new ArrayList<>(List.of(farm, farm));
        StringBuilder sql = new StringBuilder(SOURCES);
        if (from != null) { sql.append(" AND recorded_at>=?"); args.add(boundary(from)); }
        if (to != null) { sql.append(" AND recorded_at<?"); args.add(boundary(to)); }
        if (status != null) { sql.append(" AND status=?"); args.add(status.name()); }
        if (kind != null) { sql.append(" AND kind=?"); args.add(kind.name()); }
        sql.append("""
                ), page_rows AS (
                    SELECT * FROM filtered ORDER BY recorded_at DESC,id DESC LIMIT ? OFFSET ?
                )
                SELECT p.*,totals.total_elements
                FROM (SELECT count(*) AS total_elements FROM filtered) totals
                LEFT JOIN page_rows p ON true ORDER BY p.recorded_at DESC,p.id DESC
                """);
        args.add(size); args.add((long) page * size);
        return jdbc.query(sql.toString(), rows -> {
            List<PaymentHistoryDto> items = new ArrayList<>();
            long total = 0;
            while (rows.next()) {
                total = rows.getLong("total_elements");
                // The count survives an empty/out-of-range page without an extra database round trip.
                if (rows.getString("id") != null) items.add(map(rows));
            }
            return PageResponse.of(items, page, size, total);
        }, args.toArray());
    }

    private PaymentHistoryDto map(ResultSet row) throws SQLException {
        String id = row.getString("id");
        return new PaymentHistoryDto(id, Kind.valueOf(row.getString("kind")), Status.valueOf(row.getString("status")),
                row.getString("resolution_state"), row.getTimestamp("recorded_at").toInstant(), row.getLong("amount"),
                row.getString("currency"), row.getObject("order_id", UUID.class), row.getObject("plan_id", UUID.class),
                row.getObject("plan_version", Long.class), row.getString("plan_code"), row.getString("plan_name"),
                row.getString("operation"), id);
    }

    private Timestamp boundary(Instant value) {
        // Stored PostgreSQL timestamps have microsecond precision. Ceil both bounds so exact Instant
        // comparisons remain [from,to), rather than allowing the driver to round a nanosecond bound.
        Instant micros = value.truncatedTo(ChronoUnit.MICROS);
        return Timestamp.from(micros.equals(value) ? micros : micros.plus(1, ChronoUnit.MICROS));
    }
}
