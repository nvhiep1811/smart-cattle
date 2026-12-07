package com.smartcattle.core_service.domain.platform.activity;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Account activity is behavioural personal data: it is kept {@code app.activity.retention-days} (400, so a year can be
 * compared with the one before) and then deleted, every night, in batches. user_last_seen keeps only the last moment.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.activity.retention.enabled", havingValue = "true", matchIfMissing = true)
public class UserActivityRetention {
    private static final int BATCH = 10_000;
    private final JdbcTemplate jdbc;
    private final PlatformTime time;
    @Value("${app.activity.retention-days:400}")
    private int retentionDays;

    @Scheduled(cron = "${app.activity.retention-cron:0 15 3 * * *}", zone = "${operations.business-zone:Asia/Ho_Chi_Minh}")
    public void purge() {
        purgeBefore(time.today().minusDays(Math.max(31, retentionDays)));
    }

    /** Deletes days before {@code cutoff}; returns how many. */
    public int purgeBefore(java.time.LocalDate cutoff) {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update("""
                    DELETE FROM user_activity_days WHERE ctid IN (
                      SELECT ctid FROM user_activity_days WHERE activity_date < ? LIMIT ?)
                    """, cutoff, BATCH);
            total += deleted;
        } while (deleted == BATCH);
        if (total > 0) log.info("Deleted {} account activity days before {}", total, cutoff);
        return total;
    }
}
