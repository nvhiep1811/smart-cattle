package com.smartcattle.core_service.testsupport.database;

import java.net.URI;
import java.util.Set;

/** Test-only guard: an alternate port never permits a development database. */
public final class DedicatedTestDatabase {
    private DedicatedTestDatabase() { }

    public static URI requireTarget(String jdbcUrl) {
        try {
            if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) throw rejected();
            URI uri = URI.create(jdbcUrl.substring(5));
            if (!"postgresql".equals(uri.getScheme()) || uri.getHost() == null
                    || !Set.of("localhost", "127.0.0.1", "[::1]", "::1").contains(uri.getHost())
                    || (uri.getPort() != 55432 && uri.getPort() != 15432)
                    || !"/smartcattle_test".equals(uri.getRawPath())
                    || uri.getRawUserInfo() != null || uri.getRawFragment() != null) throw rejected();
            if (uri.getRawQuery() != null) {
                String query = uri.getRawQuery();
                if (!query.matches("currentSchema=[a-z][a-z0-9_]{0,62}")) throw rejected();
                String schema = query.substring("currentSchema=".length());
                if (Set.of("public", "information_schema").contains(schema) || schema.startsWith("pg_")) throw rejected();
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            throw rejected();
        }
    }

    public static String requireConfiguredTarget() {
        String value = System.getenv("SPRING_DATASOURCE_URL");
        requireTarget(value);
        return value;
    }

    /** Restore fixtures retain their own exact database/run-ledger checks; this only selects a test port. */
    public static int requireFixturePort(String value) {
        if (value == null || value.equals("55432")) return 55432;
        if (value.equals("15432")) return 15432;
        throw rejected();
    }

    private static IllegalArgumentException rejected() {
        return new IllegalArgumentException("Only the dedicated loopback smartcattle_test database on port 55432 or 15432 is permitted");
    }
}
