package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Lets the assistant read FCR the way the farm says it: a lot by its name, and, with no period named, between the
 * lot's two latest weigh rounds (an intake day, or a day most of the lot was weighed; FCR counts a weighing for its
 * day). Farm-scoped reads only; the FCR itself stays the server's.
 */
@Component
@RequiredArgsConstructor
public class FcrLotLookup {
    /** A day counts as a weigh round when this share of the lot's animals of that day were weighed. */
    static final double ROUND_SHARE = 0.8;
    private final JdbcTemplate jdbc;
    private final com.smartcattle.core_service.domain.operations.shared.OperationsClock clock;

    public record Window(LocalDateTime from, LocalDateTime to) {}

    /** The farm's lot named so: an exact name first, else the only lot whose name contains it. */
    public UUID byName(UUID farm, String name) {
        String q = name.strip();
        List<UUID> exact = jdbc.queryForList("SELECT id FROM production_batches WHERE farm_id=? AND lower(name)=lower(?)",
                UUID.class, farm, q);
        if (exact.size() == 1) return exact.getFirst();
        List<UUID> like = jdbc.queryForList("""
                SELECT id FROM production_batches WHERE farm_id=? AND lower(name) LIKE '%' || lower(?) || '%' LIMIT 2
                """, UUID.class, farm, q.replace("%", "").replace("_", ""));
        if (like.size() == 1) return like.getFirst();
        throw new AppException(ErrorCode.INVALID_INPUT, like.isEmpty() ? "No lot has this name" : "Several lots match this name");
    }

    /** Between the lot's two latest weigh rounds; with fewer, from its start to the start of today. */
    public Window latestRounds(UUID farm, UUID batch) {
        LocalDate today = clock.now().toLocalDate();
        List<LocalDate> rounds = jdbc.queryForList("""
                WITH cows AS (
                    SELECT c.id, i.entry_date, st.sold_at::date AS sold_on, x.exited_at::date AS exited_on
                    FROM cattle c
                    LEFT JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                    LEFT JOIN cattle_sale_items si ON si.farm_id=c.farm_id AND si.cattle_id=c.id
                    LEFT JOIN sale_transactions st ON st.farm_id=si.farm_id AND st.id=si.sale_transaction_id
                    LEFT JOIN cattle_exit_records x ON x.farm_id=c.farm_id AND x.cattle_id=c.id
                    WHERE c.farm_id=? AND c.production_batch_id=? AND c.deleted_at IS NULL
                ), marks AS (
                    SELECT entry_date AS day, id FROM cows WHERE entry_date IS NOT NULL
                    UNION SELECT g.measured_at::date, g.cattle_id FROM growth_records g JOIN cows c ON c.id=g.cattle_id
                    WHERE g.farm_id=?
                )
                SELECT m.day FROM marks m WHERE m.day <= ?
                GROUP BY m.day
                HAVING count(DISTINCT m.id) >= ceil(? * (SELECT count(*) FROM cows c WHERE c.entry_date <= m.day
                    AND coalesce(c.sold_on, c.exited_on, DATE '9999-12-31') >= m.day))
                ORDER BY m.day DESC LIMIT 2
                """, LocalDate.class, farm, batch, farm, today, ROUND_SHARE);
        if (rounds.size() == 2) return new Window(rounds.get(1).atStartOfDay(), rounds.get(0).atStartOfDay());
        LocalDate start = jdbc.queryForObject("SELECT start_date FROM production_batches WHERE farm_id=? AND id=?",
                LocalDate.class, farm, batch);
        LocalDate from = start == null || start.isBefore(today.minusDays(365)) ? today.minusDays(365) : start;
        if (!from.isBefore(today)) throw new AppException(ErrorCode.INVALID_INPUT, "The lot has no finished day yet");
        return new Window(from.atStartOfDay(), today.atStartOfDay());
    }
}
