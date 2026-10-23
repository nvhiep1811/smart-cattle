package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class AttachmentMigrationIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired Environment environment;
    @Autowired AttachmentIntentService service;

    @Test void additiveUpgradePreservesLegacyTablesAndData() throws Exception {
        String schema = "attachment_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String url = environment.getRequiredProperty("spring.datasource.url");
        String user = environment.getRequiredProperty("spring.datasource.username");
        String password = environment.getRequiredProperty("spring.datasource.password");
        DedicatedTestDatabase.requireTarget(url);
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            try {
            Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema).target("77").load().migrate();
            try (var statement = connection.createStatement()) {
                statement.execute("SET search_path TO " + schema);
                UUID actor = UUID.randomUUID(); UUID farm = UUID.randomUUID(); UUID chat = UUID.randomUUID(); UUID membership = UUID.randomUUID();
                statement.execute("INSERT INTO users(id,username,email,password,enabled) VALUES ('" + actor + "','upgrade_fixture','upgrade@example.test','unused',true)");
                statement.execute("INSERT INTO farms(id,name,status) VALUES ('" + farm + "','upgrade fixture','ACTIVE')");
                statement.execute("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES ('" + membership + "','" + farm + "','" + actor + "','FARM_OWNER','ACTIVE')");
                statement.execute("INSERT INTO farm_chat_conversations(id,farm_id,created_by,conversation_type,title) VALUES ('" + chat + "','" + farm + "','" + actor + "','GROUP','fixture')");
                statement.execute("INSERT INTO farm_chat_messages(id,conversation_id,sender_membership_id,content,sequence,command_key) VALUES ('" + UUID.randomUUID() + "','" + chat + "','" + membership + "','legacy message',1,'legacy')");
                statement.execute("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES ('" + UUID.randomUUID() + "','" + farm + "','" + actor + "','legacy ticket','legacy content','OTHER','NORMAL')");
                seedLegacyDiagnosis(connection, actor, farm);
                Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema).load().migrate();
                try (var result = statement.executeQuery("SELECT content FROM farm_chat_messages")) { assertThat(result.next()).isTrue(); assertThat(result.getString(1)).isEqualTo("legacy message"); }
                try (var result = statement.executeQuery("SELECT content FROM support_tickets")) { assertThat(result.next()).isTrue(); assertThat(result.getString(1)).isEqualTo("legacy content"); }
                try (var result = statement.executeQuery("SELECT to_regclass('attachments') IS NOT NULL AND to_regclass('diagnosis_records') IS NOT NULL")) {
                    assertThat(result.next()).isTrue(); assertThat(result.getBoolean(1)).isTrue();
                }
                try (var result = statement.executeQuery("SELECT description,image_object_key FROM diagnosis_records")) {
                    assertThat(result.next()).isTrue(); assertThat(result.getString(1)).isEqualTo("legacy diagnosis");
                    assertThat(result.getString(2)).contains("/diagnosis-previews/");
                }
            }
            } finally {
                // Exact schema was generated locally for this test only; never drop a shared schema.
                if (!connection.getAutoCommit()) { connection.rollback(); connection.setAutoCommit(true); }
                assertThat(schema).matches("attachment_upgrade_[a-f0-9]{32}");
                try (var statement = connection.createStatement()) { statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
            }
        }
    }

    @Test void metadataServiceRemainsDisabledByDefault() {
        assertThatThrownBy(() -> service.createDraft(null, "disabled", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)))
                .isInstanceOfSatisfying(AppException.class, exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private void seedLegacyDiagnosis(Connection connection, UUID actor, UUID farm) throws Exception {
        UUID cattle = UUID.randomUUID(); UUID preview = UUID.randomUUID();
        String digest = "0".repeat(64);
        String key = "farms/" + farm + "/diagnosis-previews/" + preview + "/" + digest + ".png";
        connection.setAutoCommit(false); // Reciprocal cattle/intake FK is deferred to commit.
        try (var statement = connection.createStatement()) {
            statement.execute("INSERT INTO cattle(id,farm_id,code,breed,sex,estimated_age_months) VALUES ('" + cattle + "','" + farm + "','fixture','fixture','FEMALE',12)");
            statement.execute("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) VALUES ('" + UUID.randomUUID() + "','" + farm + "','" + cattle + "','fixture',CURRENT_DATE,0,100,'fixture','" + actor + "')");
            statement.execute("INSERT INTO diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,created_at,expires_at,state,version,attempt_token,diagnosis_id,image_object_key,next_cleanup_at) VALUES ('" + preview + "','" + farm + "','" + cattle + "','" + actor + "','{}','" + digest + "','image/png',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '1 day','SAVED',1,'" + UUID.randomUUID() + "','" + preview + "','" + key + "',CURRENT_TIMESTAMP+INTERVAL '1 day')");
            statement.execute("INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at) VALUES ('" + preview + "','" + farm + "','" + cattle + "','" + preview + "','" + actor + "','" + key + "','image/png','HEALTHY',90,'fixture','fixture','legacy diagnosis',true,1,'fixture',CURRENT_TIMESTAMP)");
            connection.commit(); connection.setAutoCommit(true);
        }
    }

    @Test void databaseRejectsNegativeCapacityAndMalformedDraftScope() {
        assertThatThrownBy(() -> jdbc.update("UPDATE attachment_capacity SET reserved_bytes=-1 WHERE scope='GLOBAL'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attachment_drafts(id,farm_id,uploader_id,purpose,expires_at) VALUES (?,?,?,'FARM_CHAT_MESSAGE',CURRENT_TIMESTAMP+INTERVAL '1 day')",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }
}
