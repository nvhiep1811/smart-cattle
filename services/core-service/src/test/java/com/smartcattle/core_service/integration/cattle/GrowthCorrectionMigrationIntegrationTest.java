package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.integration.cattle.GrowthCorrectionTestFixture.Actor;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GrowthCorrectionMigrationIntegrationTest extends GrowthCorrectionTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        // Follow Hikari's isolated schema and the transaction-local search_path, just like native SQL.
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> "");
    }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired DataSource dataSource;

    @Test void upgradesLegacyGrowthWithoutChangingIdentityAndEnforcesScopedJournal() throws Exception {
        Actor a=owner(); UUID cow=cattle(a),id=growth(a,cow,"2026-01-11T09:00:00",220);
        String source = currentFixtureSchema();
        String schema="growth_correction_upgrade_"+UUID.randomUUID().toString().replace("-","");
        try {
            try(var connection=dataSource.getConnection()) {
                DedicatedTestDatabase.requireTarget(connection.getMetaData().getURL());
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("88").load().migrate();
            try(var connection=dataSource.getConnection()) {
                connection.setAutoCommit(false);
                for(String table:new String[]{"users","farms","farm_memberships","cattle","cattle_intake_records"}) {
                    String predicate=table.equals("users")?"id='"+a.user()+"'":table.equals("farms")?"id='"+a.farm()+"'":"farm_id='"+a.farm()+"'";
                    // Copy the legacy target projection, not SELECT * from the newer
                    // schema (V92 adds the membership alias). Preserve the old rows
                    // while leaving new-only columns to their migration/default.
                    String columns;
                    try(var projection=connection.prepareStatement("select string_agg(quote_ident(column_name),',' order by ordinal_position) "
                            +"from information_schema.columns where table_schema=? and table_name=?")) {
                        projection.setString(1,schema); projection.setString(2,table);
                        try(var rows=projection.executeQuery()) {
                            assertThat(rows.next()).isTrue(); columns=rows.getString(1);
                            assertThat(columns).isNotBlank();
                        }
                    }
                    try(var statement=connection.createStatement()) {
                        statement.executeUpdate("insert into "+schema+"."+table+"("+columns+") select "+columns+" from "+source+"."+table+" where "+predicate);
                    }
                }
                try(var statement=connection.createStatement()) {
                    statement.executeUpdate("insert into "+schema+".growth_records(id,farm_id,cattle_id,measured_at,weight_kg,note,created_at,created_by) "
                            +"select id,farm_id,cattle_id,measured_at,weight_kg,note,'2020-01-01T00:00:00Z'::timestamptz,created_by "
                            +"from "+source+".growth_records where id='"+id+"'");
                    // V88 has no retention marker added by V95. Copy its exact
                    // historical projection rather than every current column.
                    String receiptColumns="farm_id,user_id,method,route,command_key,request_hash,response,created_at";
                    statement.executeUpdate("insert into "+schema+".cattle_command_receipts("+receiptColumns+") select "+receiptColumns
                            +" from "+source+".cattle_command_receipts where farm_id='"+a.farm()+"'");
                }
                connection.commit();
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").load().migrate();
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                // JDBC command guard participates in this transaction's upgraded schema.
                jdbc.execute("set local search_path to " + schema);
                String key=jdbc.queryForObject("select command_key from cattle_command_receipts where response->>'id'=?",
                        String.class,id.toString());
                Map<String,Integer> counts=Map.of("growth_records",count("growth_records",a.farm()),
                        "cattle_command_receipts",count("cattle_command_receipts",a.farm()),
                        "cattle_audit_logs",count("cattle_audit_logs",a.farm()),
                        "sync_change_logs",count("sync_change_logs",a.farm()));
                // Current state differs: replay must return the V88 receipt, not reexecute/create.
                jdbc.update("update growth_records set weight_kg=230 where id=?",id);
                try {
                    // V88 predates authentication generations. Sign in against the upgraded account.
                    String username = jdbc.queryForObject("select username from users where id=?", String.class, a.user());
                    var session = call(post("/auth/login"), Map.of("usernameOrEmail", username, "password", "StrongPass!123"), 200);
                    assertThat(session.at("/user/id").asText()).isEqualTo(a.user().toString());
                    // Both HTTP calls share this transaction; publish the generation for the native JWT query.
                    tx.flush();
                    Actor migrated = new Actor(session.path("token").asText(), a.farm(), a.user());
                    var replay=call(as(post("/cattle/"+cow+"/growth-records"),migrated).header("Idempotency-Key",key),
                            Map.of("measuredAt","2026-01-11T09:00:00","weightKg",220,"note","original"),201);
                    assertThat(replay.path("id").asText()).isEqualTo(id.toString());
                    assertThat(replay.path("weightKg").decimalValue()).isEqualByComparingTo("220");
                    assertThat(replay.has("version")).isFalse();
                    assertThat(jdbc.queryForObject("select weight_kg from growth_records where id=?",String.class,id))
                            .isEqualTo("230.000");
                    counts.forEach((table,expected)->assertThat(count(table,a.farm())).as(table).isEqualTo(expected));
                } catch(Exception failure) { throw new IllegalStateException("Legacy API replay failed",failure); }
                jdbc.update("update growth_records set weight_kg=220 where id=?",id);
            });
            try(var connection=dataSource.getConnection()) {
                connection.setSchema(schema);
                try(var statement=connection.createStatement(); var rows=statement.executeQuery("select * from growth_records where id='"+id+"'")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("version")).isZero();
                    assertThat(rows.getTimestamp("updated_at")).isEqualTo(rows.getTimestamp("created_at"));
                    assertThat(rows.getObject("created_by")).isEqualTo(a.user());
                    assertThat(rows.getBigDecimal("weight_kg")).isEqualByComparingTo("220");
                }
                try(var statement=connection.createStatement(); var rows=statement.executeQuery("select response::text from cattle_command_receipts where response->>'id'='"+id+"'")) {
                    assertThat(rows.next()).isTrue();
                    GrowthResponse receipt=json.readValue(rows.getString(1),GrowthResponse.class);
                    assertThat(receipt.id()).isEqualTo(id);
                    assertThat(receipt.weightKg()).isEqualByComparingTo("220");
                }
                assertThat(insertJournal(connection,a.farm(),cow,id,a.user(),0,2)).isEqualTo("23514");
                assertThat(insertJournal(connection,UUID.randomUUID(),cow,id,a.user(),0,1)).isEqualTo("23503");
                assertThat(insertJournal(connection,a.farm(),UUID.randomUUID(),id,a.user(),0,1)).isEqualTo("23503");
                assertThat(insertJournal(connection,a.farm(),cow,id,a.user(),0,1)).isNull();
                assertThat(insertJournal(connection,a.farm(),cow,id,a.user(),0,1)).isEqualTo("23505");
            }
        } finally {
            // Exact generated fixture schema only; never use the datasource's configured schema.
            assertThat(schema).matches("growth_correction_upgrade_[a-f0-9]{32}");
            try(var connection=dataSource.getConnection();var statement=connection.createStatement()) {
                statement.execute("drop schema if exists "+schema+" cascade");
            }
        }
    }
    private String insertJournal(Connection connection,UUID farm,UUID cattle,UUID growth,UUID actor,long previous,long version) throws SQLException {
        try(var statement=connection.prepareStatement("""
                insert into growth_record_corrections(id,farm_id,cattle_id,growth_record_id,actor_id,reason,corrected_at,
                previous_version,version,before_values,after_values) values(?,?,?,?,?,'Correction',now(),?,?,
                '{"measuredAt":"2026-01-11T09:00:00","weightKg":220,"note":null}'::jsonb,
                '{"measuredAt":"2026-01-11T09:00:00","weightKg":230,"note":null}'::jsonb)
                """)) {
            statement.setObject(1,UUID.randomUUID());statement.setObject(2,farm);statement.setObject(3,cattle);
            statement.setObject(4,growth);statement.setObject(5,actor);statement.setLong(6,previous);statement.setLong(7,version);
            try { statement.executeUpdate();return null; } catch(SQLException rejected) {return rejected.getSQLState();}
        }
    }
}
