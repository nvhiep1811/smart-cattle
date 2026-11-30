package com.smartcattle.core_service.domain.platform.activity;

import jakarta.annotation.PreDestroy;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Notes that an account was active: the business day, the channel and the hour. A request only merges into an
 * in-memory slot (no database work on the request path); a scheduled flush writes every slot in one sorted batch —
 * user_activity_days and user_last_seen — every {@code app.activity.flush-delay} (30 s) and on shutdown. A crash loses
 * at most one interval of statistics. Writes never fail a request; a failed flush puts its slots back for the next.
 */
@Slf4j
@Component
public class UserActivityRecorder {
    /** Slots kept before new ones are dropped (about 25 MB); far above one flush interval of a busy platform. */
    static final int MAX_PENDING = 200_000;

    public enum Channel { WEB, APP }

    record Key(UUID user, LocalDate day, Channel channel) { }

    static final class Slot {
        Instant first;
        Instant last;
        int hours;

        Slot(Instant at, int hour) {
            first = at;
            last = at;
            hours = 1 << hour;
        }

        Slot merge(Slot other) {
            if (other.first.isBefore(first)) first = other.first;
            if (other.last.isAfter(last)) last = other.last;
            hours |= other.hours;
            return this;
        }
    }

    private final JdbcTemplate jdbc;
    private final PlatformTime time;
    private final Map<Key, Slot> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean warnedFull = new AtomicBoolean();

    public UserActivityRecorder(JdbcTemplate jdbc, PlatformTime time) {
        this.jdbc = jdbc;
        this.time = time;
    }

    public void record(UUID userId, Channel channel) {
        Instant now = time.now();
        ZonedDateTime local = now.atZone(time.zone());
        Key key = new Key(userId, local.toLocalDate(), channel);
        if (pending.size() >= MAX_PENDING && !pending.containsKey(key)) {
            if (warnedFull.compareAndSet(false, true)) log.warn("Account activity buffer full; dropping new slots");
            return;
        }
        pending.merge(key, new Slot(now, local.getHour()), Slot::merge);
    }

    /** Writes and clears every pending slot. Package-visible so tests flush inside their own transaction. */
    @Scheduled(fixedDelayString = "${app.activity.flush-delay:PT30S}", initialDelayString = "${app.activity.flush-delay:PT30S}")
    public synchronized void flush() {
        if (pending.isEmpty()) return;
        Map<Key, Slot> batch = new HashMap<>();
        for (Key key : List.copyOf(pending.keySet())) {
            Slot slot = pending.remove(key);
            if (slot != null) batch.put(key, slot);
        }
        warnedFull.set(false);
        // One order for every instance, so two flushes never wait on each other's rows in reverse.
        List<Map.Entry<Key, Slot>> rows = new ArrayList<>(batch.entrySet());
        rows.sort(Comparator.comparing((Map.Entry<Key, Slot> e) -> e.getKey().user())
                .thenComparing(e -> e.getKey().day()).thenComparing(e -> e.getKey().channel()));
        Map<UUID, Instant> last = new HashMap<>();
        for (var row : rows) last.merge(row.getKey().user(), row.getValue().last, (a, b) -> a.isAfter(b) ? a : b);
        try {
            // EXISTS instead of trusting the foreign key: an account deleted meanwhile must not fail the batch.
            jdbc.batchUpdate("""
                    INSERT INTO user_activity_days(user_id,activity_date,channel,first_seen_at,last_seen_at,hour_mask)
                    SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM users WHERE id=?)
                    ON CONFLICT (user_id,activity_date,channel) DO UPDATE SET
                      first_seen_at=least(user_activity_days.first_seen_at,excluded.first_seen_at),
                      last_seen_at=greatest(user_activity_days.last_seen_at,excluded.last_seen_at),
                      hour_mask=user_activity_days.hour_mask|excluded.hour_mask
                    """, rows, 500, (ps, row) -> {
                        ps.setObject(1, row.getKey().user());
                        ps.setObject(2, row.getKey().day());
                        ps.setString(3, row.getKey().channel().name());
                        ps.setTimestamp(4, Timestamp.from(row.getValue().first));
                        ps.setTimestamp(5, Timestamp.from(row.getValue().last));
                        ps.setInt(6, row.getValue().hours);
                        ps.setObject(7, row.getKey().user());
                    });
            List<Map.Entry<UUID, Instant>> seen = new ArrayList<>(last.entrySet());
            seen.sort(Map.Entry.comparingByKey());
            jdbc.batchUpdate("""
                    INSERT INTO user_last_seen(user_id,last_seen_at)
                    SELECT ?,? WHERE EXISTS (SELECT 1 FROM users WHERE id=?)
                    ON CONFLICT (user_id) DO UPDATE SET
                      last_seen_at=greatest(user_last_seen.last_seen_at,excluded.last_seen_at)
                    """, seen, 500, (ps, row) -> {
                        ps.setObject(1, row.getKey());
                        ps.setTimestamp(2, Timestamp.from(row.getValue()));
                        ps.setObject(3, row.getKey());
                    });
        } catch (RuntimeException e) {
            batch.forEach((key, slot) -> pending.merge(key, slot, Slot::merge));
            log.warn("Could not write account activity; will retry ({} slots)", batch.size(), e);
        }
    }

    @PreDestroy
    void flushOnShutdown() {
        flush();
    }

    int pendingSize() {
        return pending.size();
    }
}
