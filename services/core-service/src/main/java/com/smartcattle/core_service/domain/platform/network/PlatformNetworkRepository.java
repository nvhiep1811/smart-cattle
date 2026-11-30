package com.smartcattle.core_service.domain.platform.network;

import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.DirectoryEvent;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.FarmLine;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.MonthCount;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.NetworkFarm;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.NetworkMember;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.Place;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.ProvinceCount;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.SharedPerson;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.UnattachedAccount;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Network reads. {@code at} is the exclusive end of the business day asked for, or null for now: farms created before
 * it, memberships whose latest event before it left them ACTIVE.
 */
@Repository
@RequiredArgsConstructor
class PlatformNetworkRepository {
    static final int MAX_PROVINCE_FARMS = 300;
    static final int LIST_LIMIT = 50;
    static final int SHARED_LIMIT = 30;
    private final JdbcTemplate jdbc;

    /** Farms existing at {@code at}. Parameters: at, at. */
    private static final String FARMS_AT = "SELECT * FROM farms WHERE (?::timestamptz IS NULL OR created_at < ?)";

    /** A SQL fragment and its parameters. */
    private record Fragment(String sql, Object[] params) { }

    /**
     * Memberships ACTIVE at {@code at} (id, farm_id, user_id, farm_role, joined_at), on farms existing then: the
     * latest membership event before {@code at} decides. Now ({@code at} null) reads the membership row itself, which
     * the history mirrors, without a history lookup per membership. Ends in a WHERE clause, so callers may add
     * "AND ..." filters that the planner pushes down.
     */
    private static Fragment membersAt(Timestamp at) {
        if (at == null) {
            return new Fragment("""
                    SELECT m.id, m.farm_id, m.user_id, m.farm_role, m.created_at AS joined_at
                    FROM farm_memberships m WHERE m.status='ACTIVE'
                    """, new Object[0]);
        }
        return new Fragment("""
                SELECT m.id, m.farm_id, m.user_id, s.farm_role, m.created_at AS joined_at
                FROM farm_memberships m
                JOIN farms fa ON fa.id=m.farm_id AND fa.created_at < ?
                JOIN LATERAL (SELECT e.status, e.farm_role FROM farm_membership_events e
                              WHERE e.membership_id=m.id AND e.at < ?
                              ORDER BY e.at DESC LIMIT 1) s ON TRUE
                WHERE s.status='ACTIVE'
                """, new Object[] {at, at});
    }

    private static Object[] concat(Object[]... parts) {
        List<Object> all = new ArrayList<>();
        for (Object[] p : parts) all.addAll(java.util.Arrays.asList(p)); // may hold nulls ("now")
        return all.toArray();
    }

    // ---- summary -------------------------------------------------------------------------------------------------

    long[] totals(Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.queryForObject("WITH fa AS (" + FARMS_AT + "), ms AS (" + ms.sql() + """
                )
                SELECT (SELECT count(*) FROM fa) AS farms,
                       (SELECT count(DISTINCT user_id) FROM ms) AS people,
                       (SELECT count(*) FROM (SELECT user_id FROM ms GROUP BY user_id
                                              HAVING count(DISTINCT farm_id) > 1) x) AS shared
                """, (rs, i) -> new long[] {rs.getLong("farms"), rs.getLong("people"), rs.getLong("shared")},
                concat(new Object[] {at, at}, ms.params()));
    }

    List<SharedPerson> shared(Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.query("WITH ms AS (" + ms.sql() + """
                )
                SELECT u.id, coalesce(u.display_name, u.username) AS name, count(DISTINCT ms.farm_id) AS farms
                FROM ms JOIN users u ON u.id=ms.user_id
                GROUP BY u.id, name HAVING count(DISTINCT ms.farm_id) > 1
                ORDER BY farms DESC, name ASC, u.id ASC LIMIT ?
                """, (rs, i) -> new SharedPerson(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getLong("farms")), concat(ms.params(), new Object[] {SHARED_LIMIT}));
    }

    List<ProvinceCount> provinces(Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.query("WITH fa AS (" + FARMS_AT + "), ms AS (" + ms.sql() + """
                )
                SELECT fa.province_code, count(DISTINCT fa.id) AS farms, count(DISTINCT ms.user_id) AS people
                FROM fa LEFT JOIN ms ON ms.farm_id=fa.id
                WHERE fa.province_code IS NOT NULL
                GROUP BY fa.province_code ORDER BY fa.province_code
                """, (rs, i) -> new ProvinceCount(rs.getString("province_code"), rs.getLong("farms"),
                rs.getLong("people")), concat(new Object[] {at, at}, ms.params()));
    }

    /** Farms with no province: in Vietnam (abroad = false) or with a foreign country code (abroad = true). */
    private static final String PLACELESS = """
            fa.province_code IS NULL AND (CASE WHEN ? THEN coalesce(fa.country_code, 'VN') <> 'VN'
                                             ELSE coalesce(fa.country_code, 'VN') = 'VN' END)
            """;

    long placelessCount(Timestamp at, boolean abroad) {
        return jdbc.queryForObject("WITH fa AS (" + FARMS_AT + ") SELECT count(*) FROM fa WHERE " + PLACELESS,
                Long.class, at, at, abroad);
    }

    List<FarmLine> placeless(Timestamp at, boolean abroad) {
        Fragment ms = membersAt(at);
        return jdbc.query("WITH fa AS (" + FARMS_AT + "), ms AS (" + ms.sql() + """
                )
                SELECT fa.id, fa.name, fa.status, fa.country_code,
                       (SELECT coalesce(u.display_name, u.username) FROM ms JOIN users u ON u.id=ms.user_id
                        WHERE ms.farm_id=fa.id AND ms.farm_role='FARM_OWNER'
                        ORDER BY ms.joined_at ASC, u.id ASC LIMIT 1) AS owner_name,
                       (SELECT count(*) FROM ms WHERE ms.farm_id=fa.id) AS members
                FROM fa WHERE""" + " " + PLACELESS + " ORDER BY fa.created_at ASC, fa.id ASC LIMIT ?",
                (rs, i) -> new FarmLine(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("status"), rs.getString("country_code"), rs.getString("owner_name"),
                        rs.getLong("members")),
                concat(new Object[] {at, at}, ms.params(), new Object[] {abroad, LIST_LIMIT}));
    }

    private static final String UNATTACHED = """
            FROM users u WHERE u.platform_role IS NULL AND (?::timestamptz IS NULL OR u.created_at < ?)
              AND NOT EXISTS (SELECT 1 FROM ms WHERE ms.user_id=u.id)
            """;

    long unattachedCount(Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.queryForObject("WITH ms AS (" + ms.sql() + ") SELECT count(*) " + UNATTACHED, Long.class,
                concat(ms.params(), new Object[] {at, at}));
    }

    List<UnattachedAccount> unattached(Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.query("WITH ms AS (" + ms.sql() + ") SELECT u.id, coalesce(u.display_name, u.username) AS name,"
                        + " u.created_at, u.enabled, (SELECT s.last_seen_at FROM user_last_seen s WHERE s.user_id=u.id)"
                        + " AS last_seen_at " + UNATTACHED + " ORDER BY u.created_at DESC, u.id ASC LIMIT ?",
                (rs, i) -> new UnattachedAccount(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getBoolean("enabled"),
                        instant(rs, "last_seen_at")),
                concat(ms.params(), new Object[] {at, at, LIST_LIMIT}));
    }

    /** Every business month from the first farm's to now; the replay bar's histogram and time line. */
    List<MonthCount> months(String zone) {
        return jdbc.query("""
                WITH bounds AS (
                  SELECT date_trunc('month', coalesce(min(created_at), now()) AT TIME ZONE ?) AS first,
                         date_trunc('month', now() AT TIME ZONE ?) AS last FROM farms)
                SELECT to_char(m, 'YYYY-MM') AS month,
                  (SELECT count(*) FROM farm_membership_events e
                   WHERE e.kind IN ('JOINED','REJOINED') AND NOT e.approximate
                     AND date_trunc('month', e.at AT TIME ZONE ?) = m) AS joined,
                  (SELECT count(*) FROM farms f WHERE date_trunc('month', f.created_at AT TIME ZONE ?) = m) AS farms
                FROM bounds, generate_series(bounds.first, bounds.last, interval '1 month') m
                ORDER BY m
                """, (rs, i) -> new MonthCount(rs.getString("month"), rs.getLong("joined"), rs.getLong("farms")),
                zone, zone, zone, zone);
    }

    // ---- farms ---------------------------------------------------------------------------------------------------

    private static final String FARM_COLUMNS = """
            SELECT f.id, f.name, f.status, f.province_code, p.name AS province_name, f.country_code, f.created_at,
                   sp.name AS plan_name, coalesce(sp.price, 0) > 0 AS plan_paid
            FROM farms f
            LEFT JOIN provinces p ON p.code=f.province_code
            LEFT JOIN LATERAL (SELECT s.service_plan_id FROM farm_subscriptions s WHERE s.farm_id=f.id
                               AND s.status='ACTIVE' ORDER BY s.started_at DESC LIMIT 1) fs ON TRUE
            LEFT JOIN service_plans sp ON sp.id=fs.service_plan_id
            """;

    /** Farms of the given provinces existing at {@code at}, oldest first, up to the limit + 1. */
    List<NetworkFarm> inProvinces(String[] codes, Timestamp at) {
        return withMembers(FARM_COLUMNS + """
                 WHERE f.province_code = ANY(?::varchar[]) AND (?::timestamptz IS NULL OR f.created_at < ?)
                 ORDER BY f.created_at ASC, f.id ASC LIMIT ?
                """, new Object[] {codes, at, at, MAX_PROVINCE_FARMS + 1}, at);
    }

    Optional<NetworkFarm> farm(UUID id, Timestamp at) {
        return withMembers(FARM_COLUMNS + " WHERE f.id=? AND (?::timestamptz IS NULL OR f.created_at < ?)",
                new Object[] {id, at, at}, at).stream().findFirst();
    }

    /** Farm or member names containing the folded query (no marks, any case); current state; oldest first. */
    private static final String CARD_FILTER = """
             WHERE (?='' OR fold_vi(f.name) LIKE fold_vi(?)
                    OR EXISTS (SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id
                               WHERE m.farm_id=f.id AND m.status='ACTIVE' AND u.search_key LIKE fold_vi(?)))
            """;

    List<NetworkFarm> cards(String query, String pattern, int size, long offset) {
        return withMembers(FARM_COLUMNS + CARD_FILTER + " ORDER BY f.created_at ASC, f.id ASC LIMIT ? OFFSET ?",
                new Object[] {query, pattern, pattern, size, offset}, null);
    }

    long countCards(String query, String pattern) {
        return jdbc.queryForObject("SELECT count(*) FROM farms f" + CARD_FILTER, Long.class, query, pattern,
                pattern);
    }

    private record MemberRow(UUID farmId, UUID userId, String name, String role, Instant joinedAt, boolean enabled,
                             Instant lastSeenAt) { }

    /**
     * The farms of {@code farmSql} with their members at {@code at}, and for each member how many farms they were
     * active on then. Two narrow reads: the members of these farms, then the farm counts of those people only.
     */
    private List<NetworkFarm> withMembers(String farmSql, Object[] params, Timestamp at) {
        Map<UUID, NetworkFarm> farms = new LinkedHashMap<>();
        Map<UUID, List<NetworkMember>> members = new LinkedHashMap<>();
        jdbc.query(farmSql, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            List<NetworkMember> list = new ArrayList<>();
            members.put(id, list);
            farms.put(id, new NetworkFarm(id, rs.getString("name"), rs.getString("status"),
                    rs.getString("province_code"), rs.getString("province_name"), rs.getString("country_code"),
                    rs.getTimestamp("created_at").toInstant(), rs.getString("plan_name"),
                    rs.getBoolean("plan_paid"), list));
        }, params);
        if (farms.isEmpty()) return List.of();
        Fragment ms = membersAt(at);
        String[] ids = farms.keySet().stream().map(UUID::toString).toArray(String[]::new);
        List<MemberRow> rows = jdbc.query("WITH ms AS (" + ms.sql() + " AND m.farm_id = ANY(?::uuid[])" + """
                )
                SELECT ms.farm_id, u.id, coalesce(u.display_name, u.username) AS name, ms.farm_role, ms.joined_at,
                       u.enabled, ls.last_seen_at
                FROM ms JOIN users u ON u.id=ms.user_id
                LEFT JOIN user_last_seen ls ON ls.user_id=u.id
                ORDER BY (ms.farm_role='FARM_OWNER') DESC, ms.joined_at ASC, u.id ASC
                """, (rs, i) -> new MemberRow(rs.getObject("farm_id", UUID.class), rs.getObject("id", UUID.class),
                rs.getString("name"), rs.getString("farm_role"), rs.getTimestamp("joined_at").toInstant(),
                rs.getBoolean("enabled"), instant(rs, "last_seen_at")), concat(ms.params(), new Object[] {ids}));
        Map<UUID, Long> farmCounts = new java.util.HashMap<>();
        if (!rows.isEmpty()) {
            String[] people = rows.stream().map(r -> r.userId().toString()).distinct().toArray(String[]::new);
            jdbc.query("WITH ms AS (" + ms.sql() + " AND m.user_id = ANY(?::uuid[])"
                            + ") SELECT user_id, count(DISTINCT farm_id) AS farms FROM ms GROUP BY user_id",
                    rs -> { farmCounts.put(rs.getObject("user_id", UUID.class), rs.getLong("farms")); },
                    concat(ms.params(), new Object[] {people}));
        }
        for (MemberRow r : rows) {
            members.get(r.farmId()).add(new NetworkMember(r.userId(), r.name(), r.role(), r.joinedAt(), r.enabled(),
                    r.lastSeenAt(), farmCounts.getOrDefault(r.userId(), 1L)));
        }
        return List.copyOf(farms.values());
    }

    // ---- people --------------------------------------------------------------------------------------------------

    record Account(UUID id, String name, boolean enabled, Instant lastSeenAt) { }

    Optional<Account> account(UUID id) {
        return jdbc.query("""
                SELECT u.id, coalesce(u.display_name, u.username) AS name, u.enabled, s.last_seen_at
                FROM users u LEFT JOIN user_last_seen s ON s.user_id=u.id WHERE u.id=?
                """, (rs, i) -> new Account(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getBoolean("enabled"), instant(rs, "last_seen_at")), id).stream().findFirst();
    }

    List<Place> places(UUID userId, Timestamp at) {
        Fragment ms = membersAt(at);
        return jdbc.query("WITH ms AS (" + ms.sql() + " AND m.user_id=?" + """
                )
                SELECT f.id, f.name, f.province_code, p.name AS province_name, ms.farm_role, ms.joined_at
                FROM ms JOIN farms f ON f.id=ms.farm_id LEFT JOIN provinces p ON p.code=f.province_code
                ORDER BY (ms.farm_role='FARM_OWNER') DESC, ms.joined_at ASC, f.id ASC
                """, (rs, i) -> new Place(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("province_code"), rs.getString("province_name"), rs.getString("farm_role"),
                rs.getTimestamp("joined_at").toInstant()), concat(ms.params(), new Object[] {userId}));
    }

    // ---- events --------------------------------------------------------------------------------------------------

    private static final String EVENT_FILTER = """
             WHERE (?::uuid IS NULL OR e.user_id=?::uuid)
               AND (?::uuid IS NULL OR e.farm_id=?::uuid)
               AND (cardinality(?::varchar[])=0 OR e.kind=ANY(?::varchar[]))
            """;

    List<DirectoryEvent> events(UUID userId, UUID farmId, String[] kinds, int size, long offset) {
        return jdbc.query("""
                SELECT e.*, coalesce(u.display_name, u.username) AS user_name, f.name AS farm_name,
                       coalesce(a.display_name, a.username) AS actor_name
                FROM platform_events e
                LEFT JOIN users u ON u.id=e.user_id
                LEFT JOIN farms f ON f.id=e.farm_id
                LEFT JOIN users a ON a.id=e.actor_id
                """ + EVENT_FILTER + " ORDER BY e.at DESC, e.kind ASC, e.source_id ASC LIMIT ? OFFSET ?",
                (rs, i) -> new DirectoryEvent(rs.getString("kind") + ":" + rs.getObject("source_id", UUID.class),
                        rs.getString("kind"), rs.getTimestamp("at").toInstant(), rs.getObject("user_id", UUID.class),
                        rs.getString("user_name"), rs.getObject("farm_id", UUID.class), rs.getString("farm_name"),
                        rs.getObject("actor_id", UUID.class), rs.getString("actor_name"), rs.getString("reason"),
                        rs.getString("detail"), (Long) rs.getObject("amount")),
                userId, userId, farmId, farmId, kinds, kinds, size, offset);
    }

    long countEvents(UUID userId, UUID farmId, String[] kinds) {
        return jdbc.queryForObject("SELECT count(*) FROM platform_events e" + EVENT_FILTER, Long.class,
                userId, userId, farmId, farmId, kinds, kinds);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
