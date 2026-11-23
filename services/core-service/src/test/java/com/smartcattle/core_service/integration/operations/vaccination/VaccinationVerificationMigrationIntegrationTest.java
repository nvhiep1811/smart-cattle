package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class VaccinationVerificationMigrationIntegrationTest {
    @Autowired Environment environment;
    @Test void upgradePreservesLegacyClinicalHistoryAndEnforcesFarmLinks() throws Exception {
        String schema="vaccination_upgrade_"+UUID.randomUUID().toString().replace("-","");
        String url=environment.getRequiredProperty("spring.datasource.url");
        String user=environment.getRequiredProperty("spring.datasource.username");
        String password=environment.getRequiredProperty("spring.datasource.password");
        DedicatedTestDatabase.requireTarget(url);
        try(Connection connection=DriverManager.getConnection(url,user,password)) {
            try {
                Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("83").load().migrate();
                try(var statement=connection.createStatement()) {
                    statement.execute("SET search_path TO "+schema);
                    UUID actor=UUID.randomUUID(),farm=UUID.randomUUID(),other=UUID.randomUUID(),cattle=UUID.randomUUID(),record=UUID.randomUUID();
                    statement.execute("INSERT INTO users(id,username,email,password,enabled) VALUES ('"+actor+"','vaccination_upgrade','upgrade@example.test','unused',true)");
                    statement.execute("INSERT INTO farms(id,name,status) VALUES ('"+farm+"','legacy fixture','ACTIVE'),('"+other+"','other fixture','ACTIVE')");
                    connection.setAutoCommit(false);
                    statement.execute("INSERT INTO cattle(id,farm_id,code,breed,sex,estimated_age_months) VALUES ('"+cattle+"','"+farm+"','fixture','fixture','FEMALE',12)");
                    statement.execute("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) VALUES ('"+UUID.randomUUID()+"','"+farm+"','"+cattle+"','fixture','2026-01-01',0,100,'fixture','"+actor+"')");
                    statement.execute("INSERT INTO vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,vaccine_lot,created_by,created_at) VALUES ('"+record+"','"+farm+"','"+cattle+"','Legacy vaccine','free text dose','2026-01-02 10:00:00','OLD-LOT','"+actor+"','2026-01-02T03:00:00Z')");
                    connection.commit(); connection.setAutoCommit(true);
                    String before;
                    try(var result=statement.executeQuery("SELECT row_to_json(t)::jsonb::text FROM vaccination_records t")) {assertThat(result.next()).isTrue();before=result.getString(1);}
                    Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("84").load().migrate();
                    try(var result=statement.executeQuery("SELECT to_regclass('vaccination_execution_sessions') IS NOT NULL")) {assertThat(result.next()).isTrue();assertThat(result.getBoolean(1)).isTrue();}
                    try(var result=statement.executeQuery("SELECT (row_to_json(t)::jsonb-'execution_session_id')::text,execution_session_id IS NULL FROM vaccination_records t")) {
                        assertThat(result.next()).isTrue(); assertThat(result.getString(1)).isEqualTo(before); assertThat(result.getBoolean(2)).isTrue();
                    }
                    try(var result=statement.executeQuery("SELECT count(*) FROM vaccination_execution_record_links")) {assertThat(result.next()).isTrue();assertThat(result.getLong(1)).isZero();}
                    UUID session=UUID.randomUUID();
                    statement.execute("INSERT INTO vaccination_execution_sessions(id,farm_id,product_code,vaccine_name,dose_definition,created_by) VALUES ('"+session+"','"+other+"','OTHER','Other vaccine','label','"+actor+"')");
                    assertThatThrownBy(()->statement.execute("UPDATE vaccination_records SET execution_session_id='"+session+"' WHERE id='"+record+"'"))
                            .isInstanceOf(SQLException.class);
                    try(var result=statement.executeQuery("SELECT count(*) FROM vaccination_verification_activation WHERE activated_at>'2026-01-02T03:00:00Z'::timestamptz")) {
                        assertThat(result.next()).isTrue();assertThat(result.getLong(1)).isEqualTo(1);
                    }
                }
            } finally {
                if(!connection.getAutoCommit()){connection.rollback();connection.setAutoCommit(true);}
                assertThat(schema).matches("vaccination_upgrade_[a-f0-9]{32}");
                try(var statement=connection.createStatement()){statement.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");}
            }
        }
    }
}
