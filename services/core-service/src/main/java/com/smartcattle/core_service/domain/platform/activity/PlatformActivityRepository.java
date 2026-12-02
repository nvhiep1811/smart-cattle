package com.smartcattle.core_service.domain.platform.activity;

import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.AccountActivityDay;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.Channels;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.Day;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.Email;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.FarmUsage;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.Funnel;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.HourCell;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.StalledAccount;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.Storage;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.TopFarm;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class PlatformActivityRepository {
    private final JdbcTemplate jdbc;
    private final PlatformTime time;

    List<AccountActivityDay> accountDays(UUID userId, LocalDate since) {
        return jdbc.query("""
                SELECT activity_date, bool_or(channel='WEB') AS web, bool_or(channel='APP') AS app,
                       min(first_seen_at) AS first_at, max(last_seen_at) AS last_at, bit_or(hour_mask) AS hours
                FROM user_activity_days WHERE user_id=? AND activity_date>=?
                GROUP BY activity_date ORDER BY activity_date
                """, (rs, i) -> new AccountActivityDay(rs.getObject("activity_date", LocalDate.class),
                rs.getBoolean("web"), rs.getBoolean("app"), rs.getTimestamp("first_at").toInstant(),
                rs.getTimestamp("last_at").toInstant(), rs.getInt("hours")), userId, since);
    }

    /**
     * Active accounts per day of [from, to), each account-day under the role held at the end of that day. Each
     * membership event is a state valid from its time until the membership's next event; an account-day takes the
     * states valid at its day's end (OWNER if an active owner one, else WORKER if an active worker one, else OTHER).
     * One range join instead of a history lookup per account-day.
     */
    List<Day> days(LocalDate from, LocalDate to) {
        String zone = time.zone().getId();
        return jdbc.query("""
                WITH act AS (
                  SELECT a.user_id, a.activity_date, a.channel,
                         ((a.activity_date + 1)::timestamp AT TIME ZONE ?) AS day_end
                  FROM user_activity_days a JOIN users u ON u.id=a.user_id AND u.platform_role IS NULL
                  WHERE a.activity_date>=? AND a.activity_date<?),
                iv AS (
                  SELECT e.user_id, e.farm_role, e.status, e.at AS valid_from,
                         lead(e.at) OVER (PARTITION BY e.membership_id ORDER BY e.at) AS valid_to
                  FROM farm_membership_events e
                  WHERE e.user_id IN (SELECT user_id FROM act)),
                roles AS (
                  SELECT act.user_id, act.activity_date, act.channel,
                    CASE WHEN bool_or(iv.status='ACTIVE' AND iv.farm_role='FARM_OWNER') THEN 'OWNER'
                         WHEN bool_or(iv.status='ACTIVE' AND iv.farm_role='FIELD_WORKER') THEN 'WORKER'
                         ELSE 'OTHER' END AS role
                  FROM act LEFT JOIN iv ON iv.user_id=act.user_id AND iv.valid_from < act.day_end
                                        AND (iv.valid_to IS NULL OR iv.valid_to >= act.day_end)
                  GROUP BY act.user_id, act.activity_date, act.channel)
                SELECT d::date AS day,
                  count(DISTINCT x.user_id) FILTER (WHERE x.role='OWNER') AS owners,
                  count(DISTINCT x.user_id) FILTER (WHERE x.role='WORKER') AS workers,
                  count(DISTINCT x.user_id) FILTER (WHERE x.role='OTHER') AS others,
                  count(DISTINCT x.user_id) FILTER (WHERE x.channel='WEB') AS web,
                  count(DISTINCT x.user_id) FILTER (WHERE x.channel='APP') AS app
                FROM generate_series(?::date, ?::date - 1, interval '1 day') d
                LEFT JOIN roles x ON x.activity_date=d::date
                GROUP BY d ORDER BY d
                """, (rs, i) -> new Day(rs.getObject("day", LocalDate.class), rs.getLong("owners"),
                rs.getLong("workers"), rs.getLong("others"), rs.getLong("web"), rs.getLong("app")),
                zone, from, to, from, to);
    }

    List<HourCell> hours(LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT extract(isodow FROM a.activity_date)::int AS weekday, h AS hour,
                       count(DISTINCT (a.user_id, a.activity_date)) AS accounts
                FROM user_activity_days a JOIN users u ON u.id=a.user_id AND u.platform_role IS NULL
                CROSS JOIN generate_series(0, 23) h
                WHERE a.activity_date>=? AND a.activity_date<? AND (a.hour_mask & (1 << h))<>0
                GROUP BY 1, 2 ORDER BY 1, 2
                """, (rs, i) -> new HourCell(rs.getInt("weekday"), rs.getInt("hour"), rs.getLong("accounts")),
                from, to);
    }

    Channels channels(LocalDate from, LocalDate to) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE web AND NOT app) AS web_only,
                       count(*) FILTER (WHERE app AND NOT web) AS app_only,
                       count(*) FILTER (WHERE web AND app) AS both_channels
                FROM (SELECT a.user_id, bool_or(a.channel='WEB') AS web, bool_or(a.channel='APP') AS app
                      FROM user_activity_days a JOIN users u ON u.id=a.user_id AND u.platform_role IS NULL
                      WHERE a.activity_date>=? AND a.activity_date<? GROUP BY a.user_id) x
                """, (rs, i) -> new Channels(rs.getLong("web_only"), rs.getLong("app_only"),
                rs.getLong("both_channels")), from, to);
    }

    /** Founding a farm = being its FARM_CREATED founder in the directory log (the farm's first owner membership). */
    Funnel funnel(Instant from, Instant to) {
        return jdbc.queryForObject("""
                WITH cohort AS (
                  SELECT u.id, u.email_verified, o.source
                  FROM users u LEFT JOIN account_provisioning_origins o ON o.user_id=u.id
                  WHERE u.platform_role IS NULL AND u.created_at>=? AND u.created_at<?)
                SELECT count(*) FILTER (WHERE c.source='REGISTRATION') AS signed_up,
                  count(*) FILTER (WHERE c.source='REGISTRATION' AND c.email_verified) AS verified,
                  count(*) FILTER (WHERE c.source='REGISTRATION' AND EXISTS (
                      SELECT 1 FROM platform_events e WHERE e.kind='FARM_CREATED' AND e.user_id=c.id)) AS own_farm,
                  count(*) FILTER (WHERE c.source='REGISTRATION' AND EXISTS (
                      SELECT 1 FROM platform_events e
                      JOIN subscription_payment_settlements s ON s.farm_id=e.farm_id AND s.status='APPLIED'
                      WHERE e.kind='FARM_CREATED' AND e.user_id=c.id)) AS paid,
                  count(*) FILTER (WHERE c.source='WORKER_INVITATION') AS provisioned,
                  count(*) FILTER (WHERE c.source IS NULL) AS unknown_origin
                FROM cohort c
                """, (rs, i) -> new Funnel(rs.getLong("signed_up"), rs.getLong("verified"), rs.getLong("own_farm"),
                rs.getLong("paid"), rs.getLong("provisioned"), rs.getLong("unknown_origin")),
                Timestamp.from(from), Timestamp.from(to));
    }

    /** All-time funnel across self-registered users and pre-provenance farm founders (excludes SUPER_ADMIN and invited workers). */
    Funnel allTimeFunnel() {
        return jdbc.queryForObject("""
                WITH base AS (
                  SELECT u.id, u.email_verified, o.source,
                         EXISTS (SELECT 1 FROM platform_events e WHERE e.kind='FARM_CREATED' AND e.user_id=u.id) AS founded
                  FROM users u LEFT JOIN account_provisioning_origins o ON o.user_id=u.id
                  WHERE u.platform_role IS NULL
                ),
                cohort AS (
                  SELECT * FROM base WHERE source='REGISTRATION' OR (source IS NULL AND founded)
                )
                SELECT count(*) AS signed_up,
                  count(*) FILTER (WHERE email_verified) AS verified,
                  count(*) FILTER (WHERE founded) AS own_farm,
                  count(*) FILTER (WHERE founded AND EXISTS (
                      SELECT 1 FROM platform_events e
                      JOIN subscription_payment_settlements s ON s.farm_id=e.farm_id AND s.status='APPLIED'
                      WHERE e.kind='FARM_CREATED' AND e.user_id=cohort.id)) AS paid,
                  (SELECT count(*) FROM base WHERE source='WORKER_INVITATION') AS provisioned,
                  (SELECT count(*) FROM base WHERE source IS NULL AND NOT founded) AS unknown_origin
                FROM cohort
                """, (rs, i) -> new Funnel(rs.getLong("signed_up"), rs.getLong("verified"), rs.getLong("own_farm"),
                rs.getLong("paid"), rs.getLong("provisioned"), rs.getLong("unknown_origin")));
    }

    /** Up to 3 accounts that have not yet paid, prioritized closest to conversion (FREE_FARM -> NO_FARM -> UNVERIFIED). */
    List<StalledAccount> stalledInWindow(Instant from, Instant to) {
        return jdbc.query("""
                WITH cohort AS (
                  SELECT u.id, u.display_name, u.email, u.username, u.email_verified, u.created_at,
                         (SELECT e.farm_id FROM platform_events e
                          WHERE e.kind='FARM_CREATED' AND e.user_id=u.id ORDER BY e.at DESC LIMIT 1) AS latest_farm_id,
                         (SELECT e.at FROM platform_events e
                          WHERE e.kind='FARM_CREATED' AND e.user_id=u.id ORDER BY e.at DESC LIMIT 1) AS founded_at,
                         EXISTS (SELECT 1 FROM platform_events e
                                 JOIN subscription_payment_settlements s ON s.farm_id=e.farm_id AND s.status='APPLIED'
                                 WHERE e.kind='FARM_CREATED' AND e.user_id=u.id) AS paid
                  FROM users u JOIN account_provisioning_origins o ON o.user_id=u.id
                  WHERE u.platform_role IS NULL AND o.source='REGISTRATION'
                    AND u.created_at>=? AND u.created_at<?
                )
                SELECT c.id AS user_id,
                       CASE
                         WHEN c.latest_farm_id IS NOT NULL THEN coalesce(f.name, nullif(c.display_name, ''), c.email, c.username)
                         ELSE coalesce(nullif(c.display_name, ''), c.email, c.username)
                       END AS label,
                       CASE
                         WHEN c.latest_farm_id IS NOT NULL THEN 'FREE_FARM'
                         WHEN c.email_verified THEN 'NO_FARM'
                         ELSE 'UNVERIFIED'
                       END AS stage,
                       coalesce(c.founded_at, c.created_at) AS since_at
                FROM cohort c LEFT JOIN farms f ON f.id=c.latest_farm_id
                WHERE NOT c.paid
                ORDER BY CASE WHEN c.latest_farm_id IS NOT NULL THEN 0 WHEN c.email_verified THEN 1 ELSE 2 END,
                         coalesce(c.founded_at, c.created_at) DESC
                LIMIT 3
                """, (rs, i) -> new StalledAccount(rs.getObject("user_id", UUID.class), rs.getString("label"),
                rs.getString("stage"), rs.getTimestamp("since_at").toInstant()),
                Timestamp.from(from), Timestamp.from(to));
    }

    /** Up to 3 all-time accounts that have not yet paid, prioritized closest to conversion. */
    List<StalledAccount> stalledAll() {
        return jdbc.query("""
                WITH base AS (
                  SELECT u.id, u.display_name, u.email, u.username, u.email_verified, u.created_at, o.source,
                         (SELECT e.farm_id FROM platform_events e
                          WHERE e.kind='FARM_CREATED' AND e.user_id=u.id ORDER BY e.at DESC LIMIT 1) AS latest_farm_id,
                         (SELECT e.at FROM platform_events e
                          WHERE e.kind='FARM_CREATED' AND e.user_id=u.id ORDER BY e.at DESC LIMIT 1) AS founded_at,
                         EXISTS (SELECT 1 FROM platform_events e
                                 JOIN subscription_payment_settlements s ON s.farm_id=e.farm_id AND s.status='APPLIED'
                                 WHERE e.kind='FARM_CREATED' AND e.user_id=u.id) AS paid
                  FROM users u LEFT JOIN account_provisioning_origins o ON o.user_id=u.id
                  WHERE u.platform_role IS NULL
                ),
                cohort AS (
                  SELECT * FROM base WHERE source='REGISTRATION' OR (source IS NULL AND latest_farm_id IS NOT NULL)
                )
                SELECT c.id AS user_id,
                       CASE
                         WHEN c.latest_farm_id IS NOT NULL THEN coalesce(f.name, nullif(c.display_name, ''), c.email, c.username)
                         ELSE coalesce(nullif(c.display_name, ''), c.email, c.username)
                       END AS label,
                       CASE
                         WHEN c.latest_farm_id IS NOT NULL THEN 'FREE_FARM'
                         WHEN c.email_verified THEN 'NO_FARM'
                         ELSE 'UNVERIFIED'
                       END AS stage,
                       coalesce(c.founded_at, c.created_at) AS since_at
                FROM cohort c LEFT JOIN farms f ON f.id=c.latest_farm_id
                WHERE NOT c.paid
                ORDER BY CASE WHEN c.latest_farm_id IS NOT NULL THEN 0 WHEN c.email_verified THEN 1 ELSE 2 END,
                         coalesce(c.founded_at, c.created_at) DESC
                LIMIT 3
                """, (rs, i) -> new StalledAccount(rs.getObject("user_id", UUID.class), rs.getString("label"),
                rs.getString("stage"), rs.getTimestamp("since_at").toInstant()));
    }

    Storage storage(Instant from, Instant to) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(actual_bytes), 0) AS stored, count(*) AS files,
                       coalesce(sum(actual_bytes) FILTER (WHERE created_at>=? AND created_at<?), 0) AS added
                FROM attachments WHERE state IN ('READY','BOUND')
                """, (rs, i) -> new Storage(rs.getLong("stored"), rs.getLong("files"), rs.getLong("added")),
                Timestamp.from(from), Timestamp.from(to));
    }

    /** By when the email was queued, a column that never moves (updated_at changes with every later touch). */
    Email email(Instant from, Instant to) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE status='SENT') AS sent, count(*) FILTER (WHERE status='DEAD') AS failed
                FROM email_outbox WHERE created_at>=? AND created_at<?
                """, (rs, i) -> new Email(rs.getLong("sent"), rs.getLong("failed")),
                Timestamp.from(from), Timestamp.from(to));
    }

    /** Successful AI operations completed in the window, by meter: exact to the window, unlike the monthly buckets. */
    List<TopFarm> topFarms(Instant from, Instant to) {
        return jdbc.query("""
                SELECT f.id, f.name,
                       count(*) FILTER (WHERE o.meter='AGENT') AS agent,
                       count(*) FILTER (WHERE o.meter='VISION') AS vision
                FROM farm_ai_operations o JOIN farms f ON f.id=o.farm_id
                WHERE o.state='SUCCEEDED' AND o.completed_at>=? AND o.completed_at<?
                GROUP BY f.id, f.name
                ORDER BY count(*) DESC, f.name ASC LIMIT 5
                """, (rs, i) -> new TopFarm(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getLong("agent"), rs.getLong("vision")), Timestamp.from(from), Timestamp.from(to));
    }

    long activeAccounts(LocalDate from, LocalDate to) {
        return jdbc.queryForObject("""
                SELECT count(DISTINCT a.user_id) FROM user_activity_days a
                JOIN users u ON u.id=a.user_id AND u.platform_role IS NULL
                WHERE a.activity_date>=? AND a.activity_date<?
                """, Long.class, from, to);
    }

    boolean accountExists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE id=?)",
                Boolean.class, id));
    }

    boolean farmExists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM farms WHERE id=?)",
                Boolean.class, id));
    }

    FarmUsage farmUsage(UUID farmId, Instant monthStart, Instant monthEnd, LocalDate weekAgo) {
        return jdbc.queryForObject("""
                SELECT
                  (SELECT count(*) FROM farm_ai_operations WHERE farm_id=? AND meter='AGENT' AND state='SUCCEEDED'
                     AND completed_at>=? AND completed_at<?) AS agent,
                  (SELECT count(*) FROM farm_ai_operations WHERE farm_id=? AND meter='VISION' AND state='SUCCEEDED'
                     AND completed_at>=? AND completed_at<?) AS vision,
                  (SELECT coalesce(sum(actual_bytes), 0) FROM attachments
                     WHERE farm_id=? AND state IN ('READY','BOUND')) AS stored,
                  (SELECT count(*) FROM attachments WHERE farm_id=? AND state IN ('READY','BOUND')) AS files,
                  (SELECT count(DISTINCT a.user_id) FROM user_activity_days a
                     JOIN farm_memberships m ON m.user_id=a.user_id AND m.farm_id=? AND m.status='ACTIVE'
                     WHERE a.activity_date>=?) AS active7,
                  (SELECT count(*) FROM farm_memberships WHERE farm_id=? AND status='ACTIVE') AS members
                """, (rs, i) -> new FarmUsage(monthStart, monthEnd, rs.getLong("agent"), rs.getLong("vision"),
                rs.getLong("stored"), rs.getLong("files"), rs.getLong("active7"), rs.getLong("members")),
                farmId, Timestamp.from(monthStart), Timestamp.from(monthEnd), farmId, Timestamp.from(monthStart),
                Timestamp.from(monthEnd), farmId, farmId, farmId,
                weekAgo, farmId);
    }
}
