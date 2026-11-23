package com.smartcattle.core_service.testsupport.database;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reads live backend activity even when the observer already holds a lock in a transaction. */
public final class FreshPgActivity {
    private FreshPgActivity() { }

    public static <T> T queryForObject(JdbcTemplate jdbc, String sql, Class<T> type, Object... args) {
        // Spring binds both statements to the same connection inside the observer transaction.
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return jdbc.queryForObject(sql, type, args);
    }

    public static <T> List<T> queryForList(JdbcTemplate jdbc, String sql, Class<T> type, Object... args) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return jdbc.queryForList(sql, type, args);
    }
}
