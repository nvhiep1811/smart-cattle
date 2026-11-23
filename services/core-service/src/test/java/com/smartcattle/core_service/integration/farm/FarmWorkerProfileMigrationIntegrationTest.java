package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmWorkerProfileMigrationIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DataSource source;

    @Test void v92PreservesLegacyUserAndMembershipRows() throws Exception {
        String schema = "worker_profile_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        UUID user = UUID.randomUUID(), farm = UUID.randomUUID(), member = UUID.randomUUID();
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("smartcattle_test");
        try {
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("91").load().migrate();
            try (var connection = source.getConnection()) {
                connection.setSchema(schema);
                var legacy = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                legacy.update("""
                        insert into users(id,username,email,password,display_name,row_version,token_version,enabled,email_verified)
                        values (?,? ,?,'hash','Legacy name',4,7,true,true)
                        """, user, "legacy_" + user, user + "@example.test");
                legacy.update("insert into farms(id,name,status) values (?,'Legacy farm','ACTIVE')", farm);
                legacy.update("""
                        insert into farm_memberships(id,farm_id,user_id,farm_role,status,version,sync_scope_version)
                        values (?,?,?,'FIELD_WORKER','DISABLED',8,9)
                        """, member, farm, user);
                var beforeUser = legacy.queryForMap("select * from users where id=?", user);
                var beforeMember = legacy.queryForMap("select * from farm_memberships where id=?", member);
                Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                        .locations("classpath:db/migration").load().migrate();
                var afterUser = legacy.queryForMap("select * from users where id=?", user);
                assertThat(afterUser).containsEntry("authentication_generation", 0L);
                // Later migrations may add user columns (V150 locale); every legacy value must survive unchanged.
                assertThat(afterUser).containsAllEntriesOf(beforeUser);
                var after = legacy.queryForMap("select * from farm_memberships where id=?", member);
                assertThat(after).containsKey("required_after_authentication_generation");
                assertThat(after.remove("required_after_authentication_generation")).isNull();
                assertThat(after.remove("farm_display_name")).isNull();
                assertThat(after).isEqualTo(beforeMember);
                assertThat(legacy.queryForObject("select count(*) from information_schema.columns where table_schema=? and table_name='farm_memberships' and column_name='farm_display_name'",
                        Integer.class, schema)).isEqualTo(1);
                for (String invalid : new String[]{"", "   ", "\t", "x".repeat(151)}) {
                    assertThatThrownBy(() -> legacy.update("update farm_memberships set farm_display_name=? where id=?", invalid, member))
                            .hasRootCauseInstanceOf(SQLException.class);
                }
                legacy.update("update farm_memberships set farm_display_name='Local name' where id=?", member);
                assertThat(legacy.queryForObject("select farm_display_name from farm_memberships where id=?", String.class, member))
                        .isEqualTo("Local name");
            }
        } finally {
            assertThat(schema).matches("worker_profile_upgrade_[a-f0-9]{32}");
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }
}
