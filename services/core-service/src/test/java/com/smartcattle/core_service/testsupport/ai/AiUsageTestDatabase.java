package com.smartcattle.core_service.testsupport.ai;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.AuthenticationOriginRepository;
import com.smartcattle.core_service.domain.auth.service.AuthenticatedSessionOriginService;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.repository.MembershipSessionRepository;
import com.smartcattle.core_service.domain.farm.service.MembershipSessionAccessService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

/** Owns one isolated schema, no test-wide transaction; concurrency uses separate connections. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class AiUsageTestDatabase {
    private final String schema = "ai_usage_test_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource root;
    protected JdbcTemplate jdbc;
    protected AiUsageService usage;
    protected UUID farm;
    protected UUID owner;
    protected UUID worker;
    protected UUID conversation;
    protected final MutableClock clock = new MutableClock();
    protected SimpleMeterRegistry metrics;

    @BeforeAll protected void createOwnedSchema() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        DedicatedTestDatabase.requireTarget(url);
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
    }

    @BeforeEach protected void newFarmAndPool() {
        clock.set("2026-10-15T12:00:00Z");
        farm = UUID.randomUUID(); owner = newUser(); worker = newUser();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'AI usage fixture')", farm);
        addMember(farm, owner, "FARM_OWNER"); addMember(farm, worker, "FIELD_WORKER");
        conversation = conversation(farm, owner);
        policy(1, 1);
        metrics = new SimpleMeterRegistry();
        usage = service(EnforcementMode.ENFORCE);
        login(owner);
    }

    @AfterEach protected void clearAuthentication() {
        SecurityContextHolder.clearContext();
        if (metrics != null) metrics.close();
    }

    @AfterAll protected void removeOwnedSchema() {
        if (root != null) {
            assertThat(schema).matches("ai_usage_test_[a-f0-9]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    protected AiUsageService service(EnforcementMode mode) {
        var codec = new EntitlementPolicyCodec();
        return new AiUsageService(new AiUsageRepository(jdbc, codec),
                new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc), new OwnerPlanTermRepository(jdbc, codec))), new SubscriptionPolicyProperties(mode),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock,
                metrics, new DataSourceTransactionManager(jdbc.getDataSource()), membershipSessions());
    }

    protected MembershipSessionAccess membershipSessions() {
        return new MembershipSessionAccessService(new AuthenticatedSessionOriginService(new AuthenticationOriginRepository(jdbc)),
                new MembershipSessionRepository(jdbc));
    }

    protected UUID newUser() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'unused')",
                id, "ai_" + id, id + "@example.test");
        return id;
    }

    protected void addMember(UUID farmId, UUID actor, String role) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                UUID.randomUUID(), farmId, actor, role);
    }

    protected UUID conversation(UUID farmId, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", id, farmId, actor);
        return id;
    }

    protected void login(UUID actor) {
        User principal = User.builder().id(actor).username("test").enabled(true).build();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    protected String policy(long agent, long vision) {
        String policy = "{\"schemaVersion\":2,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\"],"
                + "\"limits\":{\"activeCattle\":100,\"workerSeats\":5,\"aiAgentMonthly\":" + agent
                + ",\"aiVisionMonthly\":" + vision + "}}";
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, owner, policy);
        return policy;
    }

    protected void startPaidTerm(Instant start, Instant end, long agent) {
        jdbc.update("UPDATE owner_plan_terms SET converted_at = ? WHERE owner_user_id = ?",
                Timestamp.from(start), owner);
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT gen_random_uuid(),owner_user_id,service_plan_id,herd_size,1240000,
                    ?,?,jsonb_set(policy_snapshot,'{limits,aiAgentMonthly}',to_jsonb(?::bigint)),policy_revision
                FROM owner_plan_terms WHERE owner_user_id=? AND price_vnd=0
                """, Timestamp.from(start), Timestamp.from(end), agent, owner);
    }

    protected AiRequest request(UUID actor, String key) {
        return request(farm, actor, AiOperationKind.AGENT_MESSAGE, conversation, key, "test input");
    }

    protected AiRequest request(UUID farmId, UUID actor, AiOperationKind kind, UUID target, String key, String input) {
        String hash = kind == AiOperationKind.VISION_PREVIEW
                ? AiRequestFingerprint.vision(target, "a".repeat(64), "image/jpeg", input)
                : AiRequestFingerprint.agent(kind, target, input);
        return new AiRequest(farmId, actor, kind, target, key, hash);
    }

    protected String key() { return clock.instant().toString().substring(0, 7) + ":" + UUID.randomUUID(); }

    protected long counter(String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT'",
                Long.class, farm);
    }

    protected String state(AiAdmissionHandle handle) {
        return jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE id=?", String.class, handle.operationId());
    }

    protected AiResultRef writeAssistant(AiAdmissionHandle handle, UUID target) {
        UUID message = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,reply_kind) VALUES (?,?,?,'ASSISTANT','Safe reply','UNSUPPORTED')",
                message, target, handle.farmId());
        return new AiResultRef(AiOperationKind.AGENT_MESSAGE, message, null, null, null);
    }

    protected static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-10-15T12:00:00Z");
        public void set(String value) { now = Instant.parse(value); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
