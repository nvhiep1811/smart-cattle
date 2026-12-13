package com.smartcattle.core_service.integration.foundation;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import javax.sql.DataSource;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class MigrationUpgradeIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void upgradePreservesLegacyIdentitiesWithoutInventingFarmMemberships() throws Exception {
        String schema = "phase1b_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        Flyway initial = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target("1").load();
        try {
            initial.migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("INSERT INTO " + schema + ".users(id,username,email,password,role) VALUES "
                        + "('00000000-0000-0000-0000-000000000010','legacy_admin','admin@example.test','preserved-hash','ROLE_ADMIN'),"
                        + "('00000000-0000-0000-0000-000000000011','legacy_worker','worker@example.test','worker-hash','ROLE_WORKER')");
                statement.execute("INSERT INTO " + schema + ".refresh_tokens(id,user_id,token,expiry_date) VALUES "
                        + "('00000000-0000-0000-0000-000000000012','00000000-0000-0000-0000-000000000010','legacy-refresh',CURRENT_TIMESTAMP + interval '1 day')");
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).locations("classpath:db/migration").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("SELECT password,platform_role FROM " + schema + ".users WHERE username='legacy_admin'")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("preserved-hash");
                    assertThat(rows.getString(2)).isEqualTo("SUPER_ADMIN");
                }
                try (var rows = statement.executeQuery("SELECT platform_role FROM " + schema + ".users WHERE username='legacy_worker'")) {
                    assertThat(rows.next()).isTrue(); assertThat(rows.getString(1)).isNull();
                }
                try (var rows = statement.executeQuery("SELECT count(*) FROM " + schema + ".farm_memberships")) {
                    rows.next(); assertThat(rows.getInt(1)).isZero();
                }
                try (var rows = statement.executeQuery("SELECT token,token_version,revoked FROM " + schema + ".refresh_tokens")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).matches("[0-9a-f]{64}");
                    assertThat(rows.getLong(2)).isZero();
                    assertThat(rows.getBoolean(3)).isTrue();
                }
            }
        } finally {
            // Only the randomly named schema created by this test; never the configured application schema.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
