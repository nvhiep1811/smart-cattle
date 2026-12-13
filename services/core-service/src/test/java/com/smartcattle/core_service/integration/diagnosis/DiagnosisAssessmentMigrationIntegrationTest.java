package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.integration.ai.VisionAssessment;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisAssessmentMigrationIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) {
        SCHEMA.bind(r);
        // Follow Hikari's isolated schema and the transaction-local search_path, just like native SQL.
        r.add("spring.jpa.properties.hibernate.default_schema", () -> "");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) {SCHEMA.drop(jdbc);}
    @Autowired DataSource source;
    @Autowired DiagnosisPreviewRepository previews;
    @Autowired DiagnosisRecordRepository records;

    @Test void upgradePreservesLegacySnapshotAndDoesNotReevaluateAtSaveOrHistory() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString()); save(id);
        String current=jdbc.queryForObject("SELECT current_schema()",String.class);
        String schema="uc10_upgrade_"+UUID.randomUUID().toString().replace("-","");
        try {
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target("89").load().migrate();
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                for(String table:List.of("users","farms","farm_memberships","cattle","cattle_intake_records","diagnosis_previews","diagnosis_records")) {
                    List<String> columns=jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema=? AND table_name=? ORDER BY ordinal_position",String.class,schema,table);
                    String names=String.join(",",columns);
                    String predicate=table.equals("users")?"id='"+actor.user()+"'":table.equals("farms")?"id='"+actor.farm()+"'":"farm_id='"+actor.farm()+"'";
                    jdbc.execute("INSERT INTO "+schema+"."+table+"("+names+") SELECT "+names+" FROM "+current+"."+table+" WHERE "+predicate);
                }
                jdbc.update("UPDATE "+schema+".diagnosis_previews SET result=result-'assessment' WHERE id=?",id);
            });
            Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();
            clearInvocations(vision);
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.execute("SET LOCAL search_path TO "+schema);
                assertThat(jdbc.queryForObject("SELECT assessment IS NULL FROM diagnosis_records WHERE id=?",Boolean.class,id)).isTrue();
                assertThat(records.find(actor.farm(),id).orElseThrow().result().assessment().status()).isEqualTo(VisionAssessment.Status.NOT_ASSESSED);
                assertThat(previews.find(actor.farm(),actor.user(),id).orElseThrow().result().assessment().status()).isEqualTo(VisionAssessment.Status.NOT_ASSESSED);
                try {
                    // V89 predates authentication generations. Sign in against the upgraded account.
                    String username = jdbc.queryForObject("select username from users where id=?", String.class, actor.user());
                    var session = call(post("/auth/login"), Map.of("usernameOrEmail", username, "password", "StrongPass!123"), 200).path("data");
                    assertThat(session.at("/user/id").asString()).isEqualTo(actor.user().toString());
                    // Both HTTP calls share this transaction; publish the generation for the native JWT query.
                    tx.flush();
                    actor = new Actor(actor.user(), actor.farm(), "Bearer " + session.path("token").asString());
                    assertThat(save(id).at("/result/assessment/reasonCodes/0").asString()).isEqualTo("LEGACY_NOT_ASSESSED");
                    assertThat(call(as(get("/diagnoses"),actor),null,200).at("/data/items/0/result/assessment/status").asString()).isEqualTo("NOT_ASSESSED");
                } catch(Exception failure) {throw new IllegalStateException("Legacy API snapshot failed",failure);}
            });
            assertThatThrownBy(() -> jdbc.update("UPDATE "+schema+".diagnosis_records SET assessment='[]'::jsonb WHERE id=?",id))
                .hasMessageContaining("ck_diagnosis_assessment_object");
            verifyNoInteractions(vision);
        } finally {
            assertThat(schema).matches("uc10_upgrade_[a-f0-9]{32}");
            assertThat(jdbc.queryForObject("SELECT current_database()",String.class)).isEqualTo("smartcattle_test");
            jdbc.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
        }
    }
}
