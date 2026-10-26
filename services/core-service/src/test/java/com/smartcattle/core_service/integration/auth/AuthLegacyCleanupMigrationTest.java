package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthLegacyCleanupMigrationTest {
    private final String schema = "auth_cleanup_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource root;
    private JdbcTemplate jdbc;

    @BeforeEach
    void legacySchema() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        DedicatedTestDatabase.requireTarget(url);
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target("69").load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
    }

    @AfterEach
    void removeOnlyThisTestSchema() {
        if (root != null) {
            assertThat(schema).matches("auth_cleanup_[0-9a-f]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void removesLegacyColumnsWithoutChangingCurrentIdentityOrPlatformRights() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id,username,email,password,role,platform_role,token_version,row_version)
                VALUES (?,'cleanup_admin','cleanup-admin@example.test','preserved-hash','ROLE_ADMIN','SUPER_ADMIN',7,3)
                """, id);
        var before = jdbc.queryForMap("""
                SELECT id,username,email,password,enabled,email_verified,platform_role,token_version,row_version
                FROM users WHERE id=?
                """, id);

        upgrade();

        assertThat(columns()).doesNotContain("must_change_password", "role");
        assertThat(jdbc.queryForMap("""
                SELECT id,username,email,password,enabled,email_verified,platform_role,token_version,row_version
                FROM users WHERE id=?
                """, id)).isEqualTo(before);
    }

    @Test
    void refusesToRemovePasswordRestrictionUntilLegacyAccountsAreResolved() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id,username,email,password,must_change_password)
                VALUES (?,'cleanup_worker','cleanup-worker@example.test','temporary-hash',true)
                """, id);

        assertThatThrownBy(this::upgrade)
                .hasStackTraceContaining("Reset legacy temporary passwords before retiring the auth flags");
        assertThat(columns()).contains("must_change_password", "role");
        assertThat(jdbc.queryForObject("SELECT must_change_password FROM users WHERE id=?", Boolean.class, id))
                .isTrue();

        jdbc.update("UPDATE users SET password='private-hash',must_change_password=false WHERE id=?", id);
        upgrade();
        assertThat(columns()).doesNotContain("must_change_password", "role");
        assertThat(jdbc.queryForObject("SELECT password FROM users WHERE id=?", String.class, id))
                .isEqualTo("private-hash");
    }

    private List<String> columns() {
        return jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema=? AND table_name='users'
                """, String.class, schema);
    }

    private void upgrade() {
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();
    }
}
