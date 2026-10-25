package com.smartcattle.core_service.integration.foundation;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Opt-in JDBC-only fixture: never starts Spring, schedulers, Redis or providers. */
@EnabledIfEnvironmentVariable(named = "POSTGRES_RESTORE_FIXTURE_MODE", matches = "seed|verify")
class PostgresRestoreFixtureToolTest {
    private static final String PREFIX = "00000000-0000-0000-0000-";
    private static UUID id(int number) { return UUID.fromString(PREFIX + String.format("%012d", number)); }
    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing fixture environment: " + name);
        return value;
    }
    private String runId() {
        String run = env("POSTGRES_RESTORE_RUN_ID");
        if (!run.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("Invalid fixture ownership");
        return run;
    }
    private String database(boolean target) {
        String name = env(target ? "POSTGRES_RESTORE_TARGET_DB" : "POSTGRES_RESTORE_SOURCE_DB");
        String expected = "sc_restore_" + (target ? "dst_" : "src_") + runId();
        if (!name.equals(expected)) throw new IllegalArgumentException("Fixture database must match run ledger");
        return name;
    }
    private Connection connect(boolean target) throws SQLException {
        String name = database(target), user = env("POSTGRES_RESTORE_USER");
        if (!user.matches("[a-z][a-z0-9_]{0,62}")) throw new IllegalArgumentException("Invalid fixture role");
        int port = DedicatedTestDatabase.requireFixturePort(System.getenv("POSTGRES_RESTORE_PORT"));
        Connection connection = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + name,
                user, env("POSTGRES_RESTORE_PASSWORD"));
        try {
            assertThat(rows(connection, "select current_database(),shobj_description(oid,'pg_database') from pg_database where datname=current_database()"))
                    .isEqualTo(List.of(name + "|smartcattle-backup:" + runId()));
            execute(connection, "set timezone='UTC'");
            return connection;
        } catch (Throwable failure) { connection.close(); throw failure; }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "POSTGRES_RESTORE_FIXTURE_MODE", matches = "seed")
    void seedOwnedSourceDatabase() throws Exception {
        try (Connection source = connect(false)) {
            assertThat(rows(source, "select tablename from pg_tables where schemaname='public'")).isEmpty();
            int port = DedicatedTestDatabase.requireFixturePort(System.getenv("POSTGRES_RESTORE_PORT"));
            Flyway.configure().dataSource("jdbc:postgresql://127.0.0.1:" + port + "/" + database(false),
                    env("POSTGRES_RESTORE_USER"), env("POSTGRES_RESTORE_PASSWORD"))
                    .locations("classpath:db/migration").schemas("public").load().migrate();
            source.setAutoCommit(false);
            for (int tenant = 0; tenant < 2; tenant++) {
                int farm = 201 + tenant, owner = 101 + tenant, worker = 111 + tenant;
                for (int actor : new int[]{owner, worker}) {
                    execute(source, "insert into users(id,username,email,password,display_name,enabled,email_verified,token_version,row_version) values (?,?,?,'fixture-only-no-login','Fixture account',true,true,4,3)",
                            id(actor), "restore_" + actor, "restore_" + actor + "@example.test");
                }
                execute(source, "insert into farms(id,name,status,country_code,province_code) values (?,?,'ACTIVE','VN','01')", id(farm), "Fixture " + tenant);
                execute(source, "insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,?,?,'FARM_OWNER')", id(401 + tenant), id(farm), id(owner));
                execute(source, "insert into farm_memberships(id,farm_id,user_id,farm_role,farm_display_name,version,sync_scope_version) values (?,?,?,'FIELD_WORKER','Tên trong trại',2,7)", id(411 + tenant), id(farm), id(worker));
                execute(source, "insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Fixture batch','2026-09-01','ACTIVE')", id(501 + tenant), id(farm));
                execute(source, "insert into cattle(id,farm_id,code,breed,sex,birth_date,production_batch_id) values (?,?,'FIXTURE','Brahman','FEMALE','2024-01-01',?)", id(601 + tenant), id(farm), id(501 + tenant));
                execute(source, "insert into cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) values (?,?,?,'Fixture','2026-09-01',1000,200,'HEALTHY',?)", id(611 + tenant), id(farm), id(601 + tenant), id(owner));
            }
            execute(source, "insert into growth_records(id,farm_id,cattle_id,measured_at,weight_kg,note,created_by,version) values (?,?,?,'2026-09-01 00:00:00',201,'corrected',?,1)", id(701), id(201), id(601), id(111));
            execute(source, "insert into growth_records(id,farm_id,cattle_id,measured_at,weight_kg,created_by) values (?,?,?,'2026-09-02 00:00:00',221,?)", id(702), id(201), id(601), id(111));
            execute(source, """
                    insert into growth_record_corrections(id,farm_id,cattle_id,growth_record_id,previous_version,version,actor_id,reason,corrected_at,before_values,after_values)
                    values (?,?,?,?,0,1,?,'Fixture calibration','2026-09-03T00:00:00Z',
                    '{"measuredAt":"2026-09-01T00:00:00","weightKg":200,"note":null}',
                    '{"measuredAt":"2026-09-01T00:00:00","weightKg":201,"note":"corrected"}')
                    """, id(711), id(201), id(601), id(701), id(101));
            execute(source, "insert into feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) values (?,?,'Fixture feed','kg',1,10,'ACTIVE')", id(801), id(201));
            execute(source, "insert into daily_feed_logs(id,farm_id,production_batch_id,feed_type_id,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,status,created_by) values (?,?,?,?,'2026-09-01 08:00:00',100,'kg',10,100,1000,'ACTIVE',?)", id(811), id(201), id(501), id(801), id(111));
            execute(source, "insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,1)", id(201), id(501));
            execute(source, "insert into feed_completeness_confirmations(id,farm_id,production_batch_id,period_from,period_to,source_revision,confirmed_by) values (?,?,?,'2026-09-01','2026-09-02',1,?)", id(821), id(201), id(501), id(101));
            String hash = "a".repeat(64);
            String key = "farms/" + id(201) + "/diagnosis-previews/" + id(901) + "/" + hash + ".png";
            execute(source, """
                    insert into diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,created_at,expires_at,state,version,attempt_token,diagnosis_id,image_object_key,next_cleanup_at)
                    values (?,?,?,?,'{"assessment":{"status":"NEEDS_REVIEW","policyVersion":"fixture"}}',?,'image/png',
                    '2026-10-01T00:00:00Z','2026-10-01T00:30:00Z','SAVED',1,?,?,?,'2026-10-01T00:30:00Z')
                    """, id(901), id(201), id(601), id(111), hash, id(902), id(901), key);
            execute(source, """
                    insert into diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at)
                    values (?,?,?,?,?,?,'image/png','HEALTHY',72.125,'fixture-model','Fixture label','Fixture description',true,123.125,'Not a clinical diagnosis','2026-10-01T00:00:01Z')
                    """, id(901), id(201), id(601), id(901), id(111), key);
            execute(source, "insert into diagnosis_image_cleanup_tasks(object_key,created_at,next_attempt_at,attempt_count) values (?,'2026-10-01T00:00:00Z','2026-10-02T00:00:00Z',2)", key.replace(id(901).toString(), id(903).toString()));
            String policy = "{\"schemaVersion\":2,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\"],\"limits\":{\"activeCattle\":100,\"workerSeats\":5,\"aiAgentMonthly\":25,\"aiVisionMonthly\":10}}";
            execute(source, "insert into service_plans(id,code,name,price,entitlement_policy,entitlement_policy_revision) values (?,'FIXTURE_PAID','Fixture paid',1000,?::jsonb,1)", id(301), policy);
            execute(source, "insert into farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) values (?,?,?,'ACTIVE','2026-10-01T00:00:00Z','2026-11-01T00:00:00Z')", id(311), id(201), id(301));
            execute(source, """
                    insert into subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,status,created_at,expires_at,entitlement_policy_snapshot,entitlement_policy_revision,entitlement_policy_origin)
                    values (?,?,?,'fixture-order',?,0,'PURCHASE','{"amount":1000,"currency":"VND"}','PREPARED',
                    '2026-10-01T00:00:00Z','2026-10-01T00:30:00Z',?::jsonb,1,'EXPLICIT')
                    """, id(321), id(201), id(101), id(301), policy);
            execute(source, "insert into farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin) values (?,?,?,?,?,'2026-10-01T00:00:00Z','2026-11-01T00:00:00Z',?::jsonb,1,'EXPLICIT')", id(331), id(201), id(301), id(311), id(321), policy);
            execute(source, "insert into subscription_payment_events(id,provider_channel,event_hash,provider_order_code,payment_link_id,provider_reference,amount,currency,provider_code,provider_success,received_at,state,subscription_order_id) values (?,'fixture-only',?,12345,'fixture-link','fixture-reference',1000,'VND','00',true,'2026-10-01T00:01:00Z','VERIFIED',?)", id(341), hash, id(321));
            execute(source, "insert into subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,status,expected_amount,paid_amount,currency,created_at,attempt_count,last_attempt_at) values (?,?,?,?,'RETRYABLE',1000,1000,'VND','2026-10-01T00:01:01Z',2,'2026-10-01T00:02:00Z')", id(351), id(321), id(341), id(201));
            execute(source, "insert into farm_ai_usage_buckets(farm_id,meter,period_start,period_end,used,reserved) values (?,'VISION','2026-10-01T00:00:00Z','2026-11-01T00:00:00Z',2,1)", id(201));
            execute(source, """
                    insert into farm_ai_operations(id,farm_id,actor_id,request_key,kind,target_id,fingerprint,meter,period_start,period_end,policy_state,policy_limit,policy_plan_id,policy_revision,policy_snapshot,state,attempt_fence,created_at,deadline,dispatched_at)
                    values (?,?,?,?,'VISION_PREVIEW',?,?,'VISION','2026-10-01T00:00:00Z','2026-11-01T00:00:00Z',
                    'EXPLICIT',10,?,1,?::jsonb,'UNCERTAIN',?,'2026-10-01T00:00:00Z','2026-10-01T00:05:00Z','2026-10-01T00:00:01Z')
                    """, id(361), id(201), id(111), "2026-10:" + id(362), id(901), hash, id(301), policy, id(363));
            execute(source, """
                    insert into cattle_command_receipts(farm_id,user_id,method,route,command_key,request_hash,response)
                    values (?,?,'PATCH','fixture/growth','fixture-key',?,'{"code":"SUCCESS","data":{"version":1}}')
                    """, id(201), id(111), hash);
            execute(source, """
                    insert into email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables,secret_payload,status,attempts,lease_token,leased_until,expires_at)
                    values (?,'fixture-email','fixture@example.test','fixture','vi','{"displayName":"Nguyễn Văn A"}',?,
                    'SENDING',2,?,'2026-10-01T00:01:00Z','2026-10-01T00:30:00Z')
                    """, id(1001), cipher(false).encrypt(Map.of("token", "fixture-only-token")), id(1002));
            execute(source, "insert into attachment_drafts(id,farm_id,uploader_id,purpose,expires_at) values (?,?,?,'SUPPORT_TICKET_CREATE','2026-10-01T00:30:00Z')", id(1101), id(201), id(111));
            execute(source, "insert into attachments(id,farm_id,uploader_id,purpose,draft_id,file_name,declared_media_type,expected_bytes,state,reserved_bytes,expires_at) values (?,?,?,'SUPPORT_TICKET_CREATE',?,'fixture.png','image/png',128,'PENDING_UPLOAD',128,'2026-10-01T00:30:00Z')", id(1102), id(201), id(111), id(1101));
            source.commit();
            assertThat(rows(source, "select count(*) from farms")).containsExactly("2");
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "POSTGRES_RESTORE_FIXTURE_MODE", matches = "verify")
    void verifyRestoredDatabase() throws Exception {
        try (Connection source = connect(false); Connection target = connect(true)) {
            List<String> tables = rows(source, "select tablename from pg_tables where schemaname='public' order by tablename");
            assertThat(tables).contains("growth_record_corrections", "email_outbox", "attachments", "farm_ai_operations");
            assertThat(rows(target, "select tablename from pg_tables where schemaname='public' order by tablename")).isEqualTo(tables);
            for (String table : tables) {
                if (!table.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("Unexpected fixture table name");
                String query = "select to_jsonb(t)::text from public.\"" + table + "\" t order by to_jsonb(t)::text limit 1001";
                List<String> expected = rows(source, query);
                assertThat(expected.size()).isLessThan(1001);
                assertThat(rows(target, query)).as("restored fixture table %s", table).isEqualTo(expected);
            }
            for (String query : List.of(
                    // Logical dumps omit dropped columns, so PostgreSQL physical attnum gaps are
                    // expected to disappear. Compare active-column order and complete type shape.
                    "select table_name,column_name,row_number() over(partition by table_name order by ordinal_position),data_type,udt_name,character_maximum_length,numeric_precision,numeric_scale,datetime_precision,is_nullable,column_default from information_schema.columns where table_schema='public' order by table_name,ordinal_position",
                    "select c.relname,k.conname,k.contype,pg_get_constraintdef(k.oid) from pg_constraint k join pg_class c on c.oid=k.conrelid join pg_namespace n on n.oid=c.relnamespace where n.nspname='public' order by c.relname,k.conname",
                    "select tablename,indexname,indexdef from pg_indexes where schemaname='public' order by tablename,indexname",
                    "select p.proname,pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='public' and p.prokind='f' order by p.proname,p.oid::regprocedure::text",
                    "select event_object_table,trigger_name,action_statement,action_timing from information_schema.triggers where trigger_schema='public' order by event_object_table,trigger_name,event_manipulation",
                    "select sequencename,start_value,min_value,max_value,increment_by,cycle,last_value from pg_sequences where schemaname='public' order by sequencename",
                    "select extname,extversion from pg_extension order by extname")) {
                assertThat(rows(target, query).stream().map(PostgresRestoreFixtureToolTest::normalizeArrayTextCast).toList())
                        .as("schema/catalog restoration").isEqualTo(rows(source, query).stream()
                                .map(PostgresRestoreFixtureToolTest::normalizeArrayTextCast).toList());
            }
            try (PreparedStatement s = target.prepareStatement("select secret_payload from email_outbox where id=?")) {
                s.setObject(1, id(1001));
                try (ResultSet r = s.executeQuery()) {
                    assertThat(r.next()).isTrue();
                    byte[] encrypted = r.getBytes(1);
                    assertThat(cipher(false).decrypt(encrypted)).isEqualTo(Map.of("token", "fixture-only-token"));
                    assertThatThrownBy(() -> cipher(true).decrypt(encrypted)).isInstanceOf(IllegalArgumentException.class);
                }
            }
            target.setAutoCommit(false);
            for (String invalid : List.of(
                    "update farm_memberships set farm_display_name=' ' where id='" + id(411) + "'",
                    "update cattle set production_batch_id='" + id(502) + "' where id='" + id(601) + "'",
                    "update growth_records set weight_kg=0 where id='" + id(701) + "'",
                    "update email_outbox set lease_token=null where id='" + id(1001) + "'",
                    "update attachments set reserved_bytes=0 where id='" + id(1102) + "'",
                    "update farm_ai_usage_buckets set used=-1 where farm_id='" + id(201) + "'")) {
                try { assertThatThrownBy(() -> execute(target, invalid)).isInstanceOf(SQLException.class); }
                finally { target.rollback(); }
            }
            execute(target, "update farm_memberships set farm_display_name='Valid fixture' where id=?", id(411));
            target.rollback();
            assertThat(rows(target, "select farm_display_name,version,sync_scope_version from farm_memberships where id='" + id(411) + "'"))
                    .containsExactly("Tên trong trại|2|7");
        }
    }

    private static EmailOutboxPayloadCipher cipher(boolean wrong) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) (wrong ? 8 : 7));
        return new EmailOutboxPayloadCipher(Base64.getEncoder().encodeToString(key));
    }

    private static String normalizeArrayTextCast(String definition) {
        // pg_dump/reparse distributes a varchar[] -> text[] cast onto literal
        // elements. Normalize only this known equivalent form, not operators,
        // predicates, identifiers, literals, collations or general casts.
        return Pattern.compile("\\(ARRAY\\[((?:'[^']*'::character varying)(?:, '[^']*'::character varying)*)\\]\\)::text\\[\\]")
                .matcher(definition).replaceAll(match -> "ARRAY[" + match.group(1)
                        .replaceAll("'[^']*'::character varying", "($0)::text") + "]");
    }

    private static void execute(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) s.setObject(i + 1, parameters[i]);
            s.execute();
        }
    }

    private static List<String> rows(Connection c, String query) throws SQLException {
        List<String> values = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement(query); ResultSet r = s.executeQuery()) {
            while (r.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                    if (i > 1) row.append('|');
                    row.append(r.getString(i));
                }
                values.add(row.toString());
            }
        }
        return values;
    }
}
