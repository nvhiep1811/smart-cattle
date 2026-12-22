package com.smartcattle.core_service.domain.operations.health;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.health.LateHealthReports.*;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository
@RequiredArgsConstructor
class LateHealthReportRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    UUID requireSale(UUID farm, UUID cow) {
        var sales = jdbc.query("""
                SELECT i.sale_transaction_id FROM cattle c
                LEFT JOIN cattle_sale_items i ON i.farm_id=c.farm_id AND i.cattle_id=c.id AND c.status='SOLD'
                WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL
                """, (r,n) -> r.getObject(1, UUID.class), farm, cow);
        if (sales.isEmpty()) throw new OperationsNotFoundException();
        available(sales.getFirst() != null, "A confirmed sale is required");
        return sales.getFirst();
    }

    Receipt save(UUID farm, UUID sale, UUID reporter, Submission submission) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO late_health_reports (id, farm_id, cattle_id, sale_id, reporter_id, report)
                    VALUES (?, ?, ?, ?, ?, ?::jsonb)
                    """, id, farm, submission.observation().cattleId(), sale, reporter, json.writeValueAsString(submission));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode late report", e);
        }
        return new Receipt(id);
    }

    List<Item> list(UUID farm, boolean reviewed, int page) {
        return jdbc.query("""
                SELECT h.*, COALESCE(i.sold_at, s.sold_at) AS sold_at, i.cattle_code, u.display_name
                FROM late_health_reports h
                JOIN sale_transactions s ON s.farm_id=h.farm_id AND s.id=h.sale_id
                JOIN cattle_sale_items i ON i.farm_id=h.farm_id AND i.sale_transaction_id=h.sale_id AND i.cattle_id=h.cattle_id
                JOIN users u ON u.id=h.reporter_id
                WHERE h.farm_id=? AND (h.reviewed_at IS NOT NULL)=?
                ORDER BY h.received_at DESC,h.id DESC LIMIT 20 OFFSET ?
                """, (r,n) -> {
            var at = r.getObject("reviewed_at", OffsetDateTime.class);
            try {
                return new Item(r.getObject("id", UUID.class), r.getObject("sale_id", UUID.class),
                        r.getString("cattle_code"), r.getObject("sold_at", LocalDateTime.class),
                        r.getObject("reporter_id", UUID.class), r.getString("display_name"),
                        r.getTimestamp("received_at").toInstant(), json.readValue(r.getString("report"), Submission.class),
                        at == null ? null : at.toInstant(), r.getObject("reviewer_id", UUID.class), r.getString("review_note"));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Cannot read late report", e);
            }
        }, farm, reviewed, page * 20);
    }

    void markReviewed(UUID farm, UUID id, UUID owner, String note) {
        int changed = jdbc.update("""
                UPDATE late_health_reports SET reviewed_at=clock_timestamp(),reviewer_id=?,review_note=?
                WHERE farm_id=? AND id=? AND reviewed_at IS NULL
                """, owner, note, farm, id);
        if (changed == 0) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM late_health_reports WHERE farm_id=? AND id=?)", Boolean.class, farm, id))) {
                throw new OperationsNotFoundException();
            }
            available(false, "Report already reviewed");
        }
    }
}
